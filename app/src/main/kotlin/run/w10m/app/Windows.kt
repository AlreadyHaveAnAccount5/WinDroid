package run.w10m.app

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import android.text.format.Formatter
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.concurrent.TimeUnit

/** Where the parts of Windows are, and the processes that work on them. */
class Windows(private val context: Context) {
    /** What is done with the drive: the first by the app, the others by the unpacker. */
    enum class Work(val title: Int, val hint: Int) {
        COPY(R.string.copying, R.string.copying_hint),
        UNPACK(R.string.unpacking, R.string.unpacking_hint),
        REPAIR(R.string.repairing, R.string.repairing_hint),
        UPDATE(R.string.updating, R.string.updating_hint),
    }

    /** What the user is asked for a pack of Windows' files for, where the app has none in it. */
    enum class Ask(val title: Int, val text: Int) {
        INSTALL(R.string.ask_install, R.string.ask_install_text),
        REPAIR(R.string.ask_repair, R.string.ask_repair_text),
        UPDATE(R.string.ask_update, R.string.ask_update_text),
    }

    /** Windows' first start on a drive, in which it sets itself up. */
    enum class FirstStart { AHEAD, BEGUN, DONE }

    private val choices = context.getSharedPreferences("choices", Context.MODE_PRIVATE)

    /** Whether Start is drawn by the phone's GPU and not by the processor. Counts from the next start of Windows. */
    var gpu: Boolean
        get() = choices.getBoolean("gpu", false)
        set(on) = choices.edit().putBoolean("gpu", on).apply()

    /** Whether there is a choice: the driver is a file of ours on Windows' drive, and not every image has it. */
    fun gpuDriver(): Boolean = File(drive, "Windows/System32/pntd3d.dll").isFile

    private val libraries = File(context.applicationInfo.nativeLibraryDir)
    private val unpacker = File(libraries, "libw10mpack.so").path

    /** What the pack holds: the drive in `c`, and beside it security.bin and signed.tsv. Made by the unpacker, and complete if it is there. */
    val files = File(context.filesDir, "windows")
    val drive = File(files, "c")

    /** Where the unpacker works: a drive that is not complete yet, or the files of an update before they are put in place. */
    private val part = File(context.filesDir, "windows.part")

    /** Whether Windows' files are in the APK. They are not in one that is built without them, as those for everybody are. */
    val packed: Boolean by lazy {
        try {
            context.assets.openFd(PACK).close()
            true
        } catch (_: FileNotFoundException) {
            false
        }
    }

    /**
     * For an app without them: the pack that the user has chosen. A copy, as it is needed again if the unpacking or
     * Windows' first start is cut off, and the file may be on a stick that is gone by then. If it is there, it is whole.
     */
    private val chosen = File(context.filesDir, PACK)
    private val coming = File(context.filesDir, "$PACK.part")
    val kernelLog = File(context.filesDir, "kernel.log")
    val unpackLog = File(context.filesDir, "unpack.log")

    /**
     * Programs to start as well once the kernel's screen is there, one to a line, `program<TAB>argument...`. For development:
     * `adb shell run-as run.w10m.app sh -c 'echo cmd.exe > files/start'`.
     */
    fun toStart(): List<String> = File(context.filesDir, "start").let { if (it.isFile) it.readLines().filter(String::isNotBlank) else emptyList() }

    /**
     * How far the first start is. What tells it is written down here and nowhere else. One that was cut off while it had
     * only BEGUN is not taken up again by Windows, and the drive has to become as it was; see [unpack].
     */
    fun firstStart(): FirstStart {
        val config = File(drive, "Windows/System32/config")
        return when {
            // The changes of the registry: Windows was started.
            !File(config, "POCKETNT.JOURNAL").exists() -> FirstStart.AHEAD
            // Made by the kernel when PhoneProvisioner is done.
            !File(config, "POCKETNT.SETUP").exists() -> FirstStart.BEGUN
            else -> FirstStart.DONE
        }
    }

    /**
     * Whether Windows does what it does only once: the first start, and the installing of the apps that come with it,
     * which goes on after that and is taken up again by the next start if it was cut off. The kernel marks the end of
     * both. The apps are installed only after the first pages that the user answers, and the second mark comes when Start is
     * there. If it does not come, something has gone wrong, and the device is kept awake for that no longer.
     */
    fun settingUp(): Boolean {
        val config = File(drive, "Windows/System32/config")
        if (firstStart() != FirstStart.DONE) return true
        if (File(config, "POCKETNT.APPS").isFile) return false
        val since = maxOf(File(config, "POCKETNT.SETUP").lastModified(), started)
        return System.currentTimeMillis() - since in 0..INSTALLING
    }

    /** The kernel announces the sound device at a start of Windows, and only when all apps are there: not in the first one. */
    fun soundComesLater() = File(drive, "Windows/System32/pntspeaker.dll").isFile && File(drive, "Windows/System32/config/POCKETNT.APPS").isFile

    /** When the kernel was started last. */
    @Volatile private var started = 0L

    /** What a pack would be good for, as the drive is now. */
    fun ask(): Ask = when {
        // The unpacker writes it last.
        !File(files, ".w10m-image").isFile -> Ask.INSTALL
        // The second: an update was cut off while it put its files in place, and what is there is neither the old nor the new.
        firstStart() == FirstStart.BEGUN || File(part, ".commit").isFile -> Ask.REPAIR
        else -> Ask.UPDATE
    }

    /** Whether Windows cannot start before the user has chosen a pack. */
    fun lacksPack() = !packed && !chosen.isFile && ask() != Ask.UPDATE

    /** Whether the app ended while it copied a pack. Asked once: what there is of the copy goes. */
    fun copyCutOff(): Boolean = coming.delete()

    /**
     * Copies the pack that the user has chosen into the app. Blocks until it is there. How much is done is null as long
     * as that cannot be said.
     */
    fun take(pack: Uri, progress: (Float?) -> Unit) {
        coming.delete()
        val source = context.contentResolver.openFileDescriptor(pack, "r") ?: throw FileNotFoundException("$pack")
        try {
            val size = source.statSize // less than 0: it comes through a pipe
            ParcelFileDescriptor.AutoCloseInputStream(source).channel.use { from ->
                RandomAccessFile(coming, "rw").channel.use { to ->
                    if (size >= 0) {
                        // The end first: it says whether this is a pack, and how much is in it. So nobody waits for half a
                        // gigabyte only to hear that it is the wrong file, or that there is no space.
                        val end = endOf(from, size)
                        from.position(end)
                        to.position(end)
                        copy(from, to, size - end) {}
                        val unpacked = look(coming)
                        chosen.delete()
                        // How much an update needs only the unpacker can say, and the same goes for what was begun already.
                        val need = end + RESERVE + if (ask() == Ask.INSTALL && !part.exists()) unpacked else 0
                        if (context.filesDir.usableSpace < need) throw IOException(tooFull(context.filesDir.usableSpace, need))
                        from.position(0)
                        to.position(0)
                        copy(from, to, end) { progress(it.toFloat() / end) }
                    } else {
                        copy(from, to, Long.MAX_VALUE) {}
                        look(coming)
                    }
                    to.force(true)
                }
            }
            if (!coming.renameTo(chosen)) throw IOException("$chosen")
        } finally {
            coming.delete()
        }
    }

    /** Where the index begins, which is all but the last 56 bytes of the rest; see crates/w10m-pack/src/index.rs. */
    private fun endOf(pack: FileChannel, size: Long): Long {
        val tail = ByteBuffer.allocate(56).order(ByteOrder.LITTLE_ENDIAN)
        while (size >= 56 && tail.hasRemaining() && pack.read(tail, size - tail.remaining()) > 0) Unit
        if (tail.hasRemaining() || String(tail.array(), 48, 8, Charsets.ISO_8859_1) != "W10MPAK1") throw IOException(context.getString(R.string.pack_wrong))
        return tail.getLong(0).takeIf { it in 0..size - 56 } ?: throw IOException(context.getString(R.string.pack_wrong))
    }

    private fun copy(from: FileChannel, to: FileChannel, size: Long, told: (Long) -> Unit) {
        val b = ByteBuffer.allocateDirect(1 shl 20)
        var done = 0L
        while (done < size) {
            b.clear().limit(minOf(size - done, b.capacity().toLong()).toInt())
            if (from.read(b) < 0) break
            b.flip()
            done += b.remaining()
            while (b.hasRemaining()) to.write(b)
            told(done)
        }
        // A stick was pulled out.
        if (done < size && size != Long.MAX_VALUE) throw IOException(context.getString(R.string.pack_cut_off))
    }

    /** Has the unpacker look at a pack, of which only the end has to be there. Gives how many bytes are in it. */
    private fun look(pack: File): Long {
        val process = ProcessBuilder(unpacker, "info", pack.path).redirectError(unpackLog).start()
        // A line for each block: number, codec, size -> size in the pack.
        val block = Regex("(\\d+) +->")
        val size = process.inputStream.bufferedReader().useLines { lines -> lines.sumOf { block.find(it)?.groupValues?.get(1)?.toLong() ?: 0L } }
        if (process.waitFor() != 0) throw IOException(context.getString(R.string.pack_wrong))
        return size
    }

    private fun tooFull(free: Long, need: Long) =
        context.getString(R.string.pack_space, Formatter.formatFileSize(context, free), Formatter.formatFileSize(context, need))

    /** The copy of the pack goes as soon as nothing can need it again. */
    fun tidy() {
        if (firstStart() == FirstStart.DONE) chosen.delete()
    }

    /** Why this device cannot run Windows at all, null if nothing is known against it. */
    fun unfit(): String? {
        // Images and views of Windows are placed and protected in units of 4 KB.
        val page = Os.sysconf(OsConstants._SC_PAGESIZE)
        return if (page == 4096L) null else context.getString(R.string.unfit_pages, page / 1024)
    }

    /**
     * Makes the drive ready to start: unpacks it if it is not there yet; brings it to the version that the app has now,
     * and leaves what Windows and the user have made or changed; and puts it back to how it was unpacked if the first start
     * was cut off. What was interrupted goes on where it was. Blocks until it is done. How much is done is null as long
     * as that cannot be said.
     */
    fun unpack(started: (Process) -> Unit, progress: (Work, Float?) -> Unit) {
        val (pack, at, size) = if (packed) {
            // From a build without them, which this one has taken the place of.
            chosen.delete()
            coming.delete()
            // Stored in the APK as it is: the unpacker reads it from there.
            context.assets.openFd(PACK).use { Triple(Os.readlink("/proc/self/fd/${it.parcelFileDescriptor.fd}"), it.startOffset, it.length) }
        } else if (chosen.isFile) {
            Triple(chosen.path, 0L, chosen.length())
        } else {
            // Windows is there and stays as it is. An update that was cut off before it changed anything cannot go on.
            part.deleteRecursively()
            return
        }
        val how = if (firstStart() == FirstStart.BEGUN) listOf("--update", "--repair") else listOf("--update")
        val process = ProcessBuilder(
            listOf(unpacker, "unpack", pack, files.path, "--at", "$at", "--size", "$size", "--progress") + how,
        ).redirectError(unpackLog).start()
        started(process)
        var error: String? = null
        process.inputStream.bufferedReader().forEachLine { line ->
            val f = line.split(" ", limit = 5)
            when (f[0]) {
                // How much there is to unpack shows only after everything was looked at.
                "p" -> progress(Work.valueOf(f[3].uppercase()), if (f[4] == "checking") null else f[1].toFloat() / f[2].toFloat().coerceAtLeast(1f))
                "d" -> unpackLog.appendText("$line\n")
                "e" -> error = line.substring(2)
            }
        }
        val code = process.waitFor()
        if (code != 0) throw IOException(error?.let(::plainly) ?: context.getString(R.string.unpack_ended, code))
        tidy()
    }

    /** What the unpacker says, in the user's words where the user can do something about it. A damaged copy is of no more use. */
    private fun plainly(error: String): String {
        SPACE.matchEntire(error)?.destructured?.let { (free, need) -> return tooFull(free.toLong() shl 20, need.toLong() shl 20) }
        if (packed || !DAMAGED.containsMatchIn(error)) return error
        chosen.delete()
        return context.getString(R.string.pack_damaged)
    }

    /** Boots the phone. The kernel serves its screen on the abstract socket `socket`; see [Link]. */
    fun startKernel(socket: String, width: Int, height: Int): Process {
        patchXboxConfig()
        kernelLog.renameTo(File(context.filesDir, "kernel.last.log")) // what a restart was for
        started = System.currentTimeMillis()
        val limited = !limit.lifted()
        spare = if (limited) List(SPARE) { ProcessBuilder("/system/bin/cat").start() } else emptyList()
        return ProcessBuilder(
            File(libraries, "libpocketnt.so").path,
            "--root", drive.path, "--log", kernelLog.path, "-v", "--no-console", "--session", socket, "--boot",
        ).directory(context.filesDir).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(kernelLog)).apply {
            environment()["TMPDIR"] = context.cacheDir.path
            environment()["POCKETNT_SCREEN_SIZE"] = "${width}x$height"
            environment()["POCKETNT_LOG_LIMIT"] = "4000000"
            // Said in either case: a kernel that is older than the driver takes it for every program if nothing is said.
            environment()["POCKETNT_GPU"] = if (gpu && gpuDriver()) "1" else "0"
            // How many processes Windows may have. The kernel ends suspended apps before it goes over, as Windows does
            // when memory is short.
            environment()["POCKETNT_PROCESSES"] = if (limited) "$PROCESSES" else "0"
            environment()["POCKETNT_SUSPENDED"] = "${suspendedApps()}"
            if (limited) environment()["POCKETNT_CANARY"] = spare.mapNotNull(::pidOf).joinToString(",")
            environment()["POCKETNT_LOGTIME"] = "1"  // seconds before each line, to see what waits for what
        }.start()
    }

    /**
     * Removes the expired SmartGlass signature line from Xbox's bundled `7.rsrc` (expirationDate 2024-01-01) so
     * `Microsoft.Xbox.SmartGlass.dll` takes its unsigned configuration path and Xbox opens normally.
     */
    private fun patchXboxConfig() {
        fun childIgnoreCase(dir: File, name: String): File? =
            dir.listFiles()?.firstOrNull { it.name.equals(name, ignoreCase = true) }

        val windowsApps = childIgnoreCase(drive, "Data")
            ?.let { childIgnoreCase(it, "Programs") }
            ?.let { childIgnoreCase(it, "WindowsApps") }
            ?: return
        val xboxDirs = windowsApps.listFiles { f ->
            f.isDirectory && f.name.startsWith("Microsoft.XboxApp_", ignoreCase = true)
        } ?: return
        for (pkg in xboxDirs) {
            val rsrc = childIgnoreCase(pkg, "_Resources")?.let { childIgnoreCase(it, "7.rsrc") } ?: continue
            if (!rsrc.isFile) continue
            runCatching {
                val text = rsrc.readText(Charsets.UTF_8)
                val marker = "// SGSignature:"
                if (!text.contains(marker)) return@runCatching
                val updated = text.lineSequence().filterNot { it.startsWith(marker) }.joinToString("\r\n")
                rsrc.writeText(updated, Charsets.UTF_8)
            }
        }
    }

    /**
     * Started just before the kernel, only to be there. When all apps together have more than 32 child processes, Android
     * ends those first that it has known longest. That would be the kernel's host, and with it all of Windows; so it is
     * one of these, and the kernel, which looks after them, then makes do with fewer processes. They wait for input that
     * never comes, and end with the app.
     */
    private var spare = emptyList<Process>()

    /** How many apps that are not in front may stay in memory. Each has 30 to 200 MB; Windows does not hear that Android has little left. */
    private fun suspendedApps(): Int {
        val info = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val gigabytes = info.totalMem / 1e9 // a phone sold with 6 GB says 5.4 to 5.9
        return if (gigabytes < 4.5) 3 else if (gigabytes < 7) 5 else 8
    }

    private fun pidOf(p: Process): Int? = Regex("pid=(\\d+)").find("$p")?.groupValues?.get(1)?.toInt()

    val limit = ChildLimit(context)

    /** Why the kernel ended. */
    fun why(code: Int): String = when (code) {
        128 + OsConstants.SIGKILL -> context.getString(if (limit.lifted()) R.string.ended_killed else R.string.ended_limit)
        128 + OsConstants.SIGSYS -> context.getString(R.string.ended_forbidden)
        else -> context.getString(R.string.ended_code, code)
    } + "\n\n" + tail(kernelLog, 600)

    fun end(process: Process, byItself: Boolean) {
        val old = spare
        spare = emptyList()
        if (!byItself || !process.waitFor(2, TimeUnit.SECONDS)) process.destroy()
        if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
        old.forEach(Process::destroy)
        endStrays()
    }

    /** Ends processes of ours that a killed app left behind, and the kernel's that outlive their session. */
    fun endStrays() {
        val self = android.os.Process.myPid()
        for (p in File("/proc").listFiles().orEmpty()) {
            val pid = p.name.toIntOrNull() ?: continue
            if (pid == self) continue
            // Other users' processes cannot be read.
            val program = runCatching { Os.readlink("$p/exe") }.getOrNull() ?: continue
            if (File(program).parentFile == libraries) android.os.Process.killProcess(pid)
        }
    }

    companion object {
        /** The asset, and the copy. */
        private const val PACK = "windows.w10p"

        /** What the unpacker leaves free, too. */
        private const val RESERVE = 100L shl 20

        /** From crates/w10m-pack: unpack.rs; index.rs, lzma.rs and cm.rs. */
        private val SPACE = Regex("not enough space: (\\d+) MB are free, (\\d+) MB are needed")
        private val DAMAGED = Regex("damaged|an? (empty )?block |than expected|beyond the block")

        private const val INSTALLING = 20 * 60 * 1000L

        /** Of the 32 child processes that Android leaves to all apps: these, two for other apps, and Windows' own. */
        private const val SPARE = 2
        private const val PROCESSES = 28

        /** The end of a log, whole lines. */
        fun tail(file: File, bytes: Int): String = try {
            RandomAccessFile(file, "r").use {
                val from = (it.length() - bytes).coerceAtLeast(0)
                val b = ByteArray((it.length() - from).toInt())
                it.seek(from)
                it.readFully(b)
                String(b).let { s -> if (from > 0) s.substringAfter('\n') else s }
            }
        } catch (_: IOException) {
            ""
        }
    }
}
