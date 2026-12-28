// Waits until the phone has provisioned itself and its app databases are at rest, then runs a program and waits again.
//   settle.exe SECONDS QUIET [PROGRAM ARGS...]
// SECONDS: at most, for each of the two waits. QUIET: how long none of the databases may have changed.
// Result: 0, or 1 if a time ran out, or 2 if the program could not be started.
// link: kernelbase.dll ntdll.dll
#include "test.h"
IMPORT void Sleep(u32);
IMPORT const u16* GetCommandLineW(void);
IMPORT i32 NtQueryWnfStateData(const u64*, const void*, const void*, u32*, void*, u32*);
IMPORT int GetFileAttributesExW(const u16*, u32, void*);
IMPORT int CreateProcessW(const u16*, u16*, void*, void*, int, u32, void*, const u16*, void*, void*);
IMPORT u32 WaitForSingleObject(HANDLE, u32);
IMPORT int GetExitCodeProcess(HANDLE, u32*);

static const u16* const kFiles[] = {
    L"C:\\Data\\ProgramData\\Microsoft\\Windows\\AppRepository\\StateRepository-Machine.srd",
    L"C:\\Data\\ProgramData\\Microsoft\\Windows\\AppRepository\\StateRepository-Machine.srd-wal",
    L"C:\\Data\\ProgramData\\Microsoft\\Windows\\AppRepository\\StateRepository-Deployment.srd",
    L"C:\\Data\\ProgramData\\Microsoft\\Windows\\AppRepository\\StateRepository-Deployment.srd-wal",
    L"C:\\Data\\Users\\System\\AppData\\Local\\PackageManager\\pacman.edb",
    L"C:\\Data\\Users\\System\\AppData\\Local\\PackageManager\\EDB.log",
    L"C:\\Data\\Users\\System\\AppData\\Local\\TileDataLayer\\Database\\EDB.log",
};

typedef struct { u32 attributes, created[2], read[2], written[2], size_high, size_low; } FileData;

static u32 stamp(void) {
    u32 sum = 0;
    for (u32 i = 0; i < sizeof kFiles / sizeof *kFiles; ++i) {
        FileData d;
        if (!GetFileAttributesExW(kFiles[i], 0, &d)) continue;
        sum = sum * 31 + d.written[0];
        sum = sum * 31 + d.written[1];
        sum = sum * 31 + d.size_low;
    }
    return sum;
}

static int provisioned(void) {
    static const u64 kComplete = 0x0c900b29a3bc0875;  // WNF_DEVM_PROVISIONING_COMPLETE
    u32 change = 0, size = 16, data[4] = {0};
    return !NtQueryWnfStateData(&kComplete, 0, 0, &change, data, &size) && change;
}

static int settle(u32 seconds, u32 quiet) {
    const u32 begin = GetTickCount();
    u32 last = stamp(), since = begin;
    int complete = 0;
    while (GetTickCount() - begin < seconds * 1000) {
        Sleep(500);
        if (!complete && provisioned()) {
            complete = 1, since = GetTickCount();
            say("provisioning complete after %d s\n", (since - begin) / 1000);
        }
        const u32 now = stamp();
        if (now != last) last = now, since = GetTickCount();
        if (complete && GetTickCount() - since > quiet * 1000) {
            say("at rest after %d s\n", (since - begin) / 1000);
            return 1;
        }
    }
    say("not at rest after %d s (provisioning %s)\n", seconds, complete ? "complete" : "not complete");
    return 0;
}

static u32 number(const u16** at) {
    u32 v = 0;
    while (**at == ' ') ++*at;
    for (; **at >= '0' && **at <= '9'; ++*at) v = v * 10 + (**at - '0');
    return v;
}

void start(void) {
    const u16* line = GetCommandLineW();
    if (*line == '"') for (++line; *line && *line != '"'; ++line) {}
    while (*line && *line != ' ') ++line;
    const u32 seconds = number(&line), quiet = number(&line);
    while (*line == ' ') ++line;
    if (!settle(seconds, quiet)) ExitProcess(1);
    if (!*line) ExitProcess(0);

    static u16 command[2048];
    u32 n = 0;
    while (line[n] && n < 2047) command[n] = line[n], ++n;
    // STARTUPINFOW with STARTF_USESTDHANDLES: what the program prints comes out where this one's words do.
    u32 info[26] = {104}, code = 0;
    info[15] = 0x100;
    for (u32 i = 0; i < 3; ++i) ((HANDLE*)(info + 20))[i] = GetStdHandle(-10 - i);
    struct { HANDLE process, thread; u32 pid, tid; } made;
    if (!CreateProcessW(0, command, 0, 0, 1, 0, 0, 0, info, &made)) {
        say("%S: error %d\n", command, GetLastError());
        ExitProcess(2);
    }
    if (WaitForSingleObject(made.process, seconds * 1000)) say("%S: still running\n", command);
    else GetExitCodeProcess(made.process, &code), say("%S: result %x\n", command, code);
    ExitProcess(settle(seconds, quiet) ? 0 : 1);
}
