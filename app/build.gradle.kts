import javax.inject.Inject
import org.gradle.process.ExecOperations

plugins {
    id("com.android.application") version "9.5.3"
}

val top: File = rootDir.parentFile
providers.gradleProperty("w10m.build").orNull?.let { layout.buildDirectory = top.resolve(it) }

val appVersion = "0.7.6"
// GitHub Release hosting the matching windows.w10p image for this APK.
// Bump w10m.imageTag (or the default below) when a release ships a new windows.w10p;
// keep it pinned to the previous tag for APK/kernel-only hotfixes so users do not re-download unchanged images.
val imageRepo = providers.gradleProperty("w10m.imageRepo").getOrElse("WindySha/WinDroid")
val imageTag = providers.gradleProperty("w10m.imageTag").getOrElse("v$appVersion")
val imageAsset = providers.gradleProperty("w10m.imageAsset").getOrElse("windows.w10p")

android {
    namespace = "run.w10m.app"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    ndkVersion = "28.2.13676358" // the compiler and linker of the crates, and to strip the executables

    defaultConfig {
        applicationId = "run.w10m.app"
        minSdk = 31
        // Not 28, which would allow execve() and execmod for files of the app: see docs/research/05-app-packaging.md.
        targetSdk = 36
        versionCode = 14
        versionName = appVersion
        buildConfigField("String", "IMAGE_REPO", "\"$imageRepo\"")
        buildConfigField("String", "IMAGE_TAG", "\"$imageTag\"")
        buildConfigField("String", "IMAGE_ASSET", "\"$imageAsset\"")
        ndk { abiFilters += "arm64-v8a" }
        // Beside the installation that somebody else is testing.
        providers.gradleProperty("w10m.suffix").orNull?.let { applicationIdSuffix = it }
    }
    buildFeatures { buildConfig = true }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // For one's own phone. Releases are signed again with the project's key: scripts/sign_apk.sh.
            signingConfig = signingConfigs["debug"]
        }
    }
    // The unpacker reads the pack inside of the APK, which works only when it is stored as it is.
    androidResources { noCompress += "w10p" }
    // Executables run from nativeLibraryDir, so they must be there as files.
    packaging { jniLibs { useLegacyPackaging = true } }
    lint { checkReleaseBuilds = false }
}

kotlin { jvmToolchain(21) }

/** A crate for the phone, built with cargo; cargo knows itself when there is nothing to do. */
abstract class Cargo @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:Internal abstract val crate: DirectoryProperty
    @get:Internal abstract val ndk: DirectoryProperty

    @TaskAction
    fun run() {
        // rustup puts cargo into the user's directory; whether that is on the PATH depends on who starts Gradle.
        val places = System.getenv("PATH").orEmpty().split(File.pathSeparator) + (System.getProperty("user.home") + "/.cargo/bin")
        val cargo = places.map { File(it, "cargo") }.firstOrNull { it.canExecute() }
            ?: throw GradleException("no cargo: install Rust (https://rustup.rs) and `rustup target add aarch64-linux-android`")
        // The only directory there is the one for this computer: darwin-x86_64, linux-x86_64.
        val tools = ndk.get().dir("toolchains/llvm/prebuilt").asFile.listFiles().orEmpty().map { it.resolve("bin") }.firstOrNull { it.isDirectory }
            ?: throw GradleException("no compiler in the NDK ${ndk.get()}")
        exec.exec {
            workingDir = crate.get().asFile
            commandLine(cargo.path, "build", "--release", "--locked", "--target", "aarch64-linux-android")
            // Before what ~/.cargo/config.toml says, so that every computer builds the same. 31 is minSdk.
            environment("CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER", tools.resolve("aarch64-linux-android31-clang").path)
            environment("CC_aarch64_linux_android", tools.resolve("aarch64-linux-android31-clang").path)
            environment("CXX_aarch64_linux_android", tools.resolve("aarch64-linux-android31-clang++").path)
            environment("AR_aarch64_linux_android", tools.resolve("llvm-ar").path)
            // Messages name source files: not with the folders, and so the user name, of whoever builds.
            val folders = listOf((System.getenv("CARGO_HOME") ?: (System.getProperty("user.home") + "/.cargo")) to "/cargo", workingDir.parentFile.parent to "/WinDroid")
            environment("CARGO_ENCODED_RUSTFLAGS", folders.joinToString("\u001f") { (from, to) -> "--remap-path-prefix=$from=$to" })
            environment("CFLAGS_aarch64_linux_android", folders.joinToString(" ") { (from, to) -> "-ffile-prefix-map=$from=$to" })
        }
    }
}

/** Executables under the names that Android extracts, lib*.so, and libraries that have them already. */
abstract class Executables : DefaultTask() {
    @get:InputFiles abstract val files: ConfigurableFileCollection
    @get:OutputDirectory abstract val out: DirectoryProperty

    @TaskAction
    fun run() {
        val dir = out.get().dir("arm64-v8a").asFile
        dir.deleteRecursively()
        dir.mkdirs()
        for (f in files.files.filter { it.isFile }) f.copyTo(File(dir, if (f.extension == "so") f.name else "lib${f.name.replace("-", "")}.so"))
        require(File(dir, "libpocketnt.so").isFile) { "no kernel: set w10m.kernel to the directory with pocketnt" }
    }
}

/** The packed Windows files as an asset, or none. */
abstract class Image : DefaultTask() {
    @get:InputFile @get:Optional @get:PathSensitive(PathSensitivity.NONE) abstract val pack: RegularFileProperty
    /** Our camera component for 32-bit programs, for a Windows whose image does not have it yet (Windows.addFiles), or none. */
    @get:InputFile @get:Optional @get:PathSensitive(PathSensitivity.NONE) abstract val camera: RegularFileProperty
    /** Files of Windows for the same purpose, or none. */
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val more: ConfigurableFileCollection
    @get:Internal abstract val moreFrom: DirectoryProperty
    @get:OutputDirectory abstract val out: DirectoryProperty
    /**
     * Updating an APK in place leaves a hole as large as the old pack, and with what was in it: with these gone it is
     * written anew.
     */
    @get:Internal abstract val apks: ListProperty<File>

    @TaskAction
    fun run() {
        apks.get().forEach { it.deleteRecursively() }
        val to = out.get().file("windows.w10p").asFile
        to.delete()
        pack.orNull?.asFile?.copyTo(to)
        val add = out.get().dir("add").asFile
        add.deleteRecursively()
        out.get().file("pntcamera32").asFile.delete() // where earlier builds put it
        camera.orNull?.asFile?.copyTo(File(add, "Windows/SysArm32/pntcamera.dll"), overwrite = true)
        moreFrom.orNull?.asFile?.let { from -> more.files.filter { it.isFile }.forEach { it.copyTo(File(add, it.relativeTo(from).path), overwrite = true) } }
    }
}

/** Says at every build, even a quiet one, that the APK is one without Windows. */
abstract class Without : DefaultTask() {
    @get:Internal abstract val why: Property<String>

    @TaskAction
    fun run() = logger.quiet("The APK is built without Windows' files: ${why.get()}. The app asks its user for a pack.")
}

// The NDK above. If the SDK does not have it, the one that the environment names; without that Gradle fetches it, or says what to do.
val compiler = androidComponents.sdkComponents.run {
    val named = providers.environmentVariable("ANDROID_NDK_HOME")
    val version = android.ndkVersion
    sdkDirectory.flatMap { if (named.isPresent && !it.dir("ndk/$version").asFile.isDirectory) layout.dir(named.map(::File)) else ndkDirectory }
}
val unpacker = tasks.register<Cargo>("unpacker") {
    crate = top.resolve("crates/w10m-pack")
    ndk = compiler
}
val screen = tasks.register<Cargo>("screen") {
    crate = top.resolve("crates/w10m-screen")
    ndk = compiler
}
val camera = tasks.register<Cargo>("camera") {
    crate = top.resolve("crates/w10m-camera")
    ndk = compiler
}
val sound = tasks.register<Cargo>("sound") {
    crate = top.resolve("crates/w10m-sound")
    ndk = compiler
}
val executables = tasks.register<Executables>("executables") {
    dependsOn(unpacker, screen, camera, sound)
    val kernel = top.resolve(providers.gradleProperty("w10m.kernel").get())
    files.from(top.resolve("crates/w10m-pack/target/aarch64-linux-android/release/w10m-pack"))
    files.from(top.resolve("crates/w10m-screen/target/aarch64-linux-android/release/libw10mscreen.so"))
    files.from(top.resolve("crates/w10m-camera/target/aarch64-linux-android/release/libw10mcamera.so"))
    files.from(top.resolve("crates/w10m-sound/target/aarch64-linux-android/release/libw10msound.so"))
    files.from(listOf("pocketnt", "pntgpu").map { kernel.resolve(it) })
}
val packName = providers.gradleProperty("w10m.pack").getOrElse("")
val packFile = top.resolve(packName).takeIf { packName.isNotEmpty() && it.isFile }
val without = tasks.register<Without>("without") {
    why = if (packName.isEmpty()) "w10m.pack is empty" else "there is no ${top.resolve(packName)} (w10m.pack)"
}
val image = tasks.register<Image>("image") {
    if (packFile != null) pack = packFile else dependsOn(without)
    // Made by kernel/driver/camera/build.sh, which needs an image: an APK built without one does not have it.
    top.resolve("work/build/driver/camera/arm/pntcamera.dll").takeIf { it.isFile }?.let { camera = it }
    // These are Microsoft's, so only an APK for one's own phone may have them, and only when the build is told to.
    providers.gradleProperty("w10m.add").orNull?.takeIf { it.isNotEmpty() }?.let {
        val from = top.resolve(it)
        require(from.isDirectory) { "there is no directory $from (w10m.add)" }
        moreFrom = from
        more.from(fileTree(from) { include("Windows/**") })
    }
    apks = listOf("outputs/apk", "intermediates/incremental/packageDebug", "intermediates/incremental/packageRelease").map { layout.buildDirectory.get().file(it).asFile }
}

androidComponents {
    onVariants {
        it.sources.jniLibs?.addGeneratedSourceDirectory(executables, Executables::out)
        it.sources.assets?.addGeneratedSourceDirectory(image, Image::out)
    }
}
