// Starts a program the way oobe.exe starts AppPreInstaller.exe: LaunchAppSvc gives it the token of its own chamber.
//   chamber.exe PROGRAM
// Result: that of the program.
// link: kernelbase.dll ntdll.dll secruntime.dll
#include "test.h"
IMPORT const u16* GetCommandLineW(void);
IMPORT u32 WaitForSingleObject(HANDLE, u32);
IMPORT int GetExitCodeProcess(HANDLE, u32*);
IMPORT i32 CreateProcessInChamber(const u16*, const u16*, const u16*, u16*, int, u32, void*, void*, void*);

void start(void) {
    const u16* c = GetCommandLineW();
    while (*c && *c != ' ') ++c;
    while (*c == ' ') ++c;
    static u64 startup[13], info[3];
    *(u32*)startup = sizeof startup;
    const i32 r = CreateProcessInChamber(0, 0, c, 0, 0, 0, 0, startup, info);
    say("%S in its chamber: start %x", c, r);
    if (r < 0) ExitProcess((u32)r);
    u32 code = 0;
    WaitForSingleObject((HANDLE)info[0], 0xffffffff);
    GetExitCodeProcess((HANDLE)info[0], &code);
    say(", result %x\n", code);
    ExitProcess(code);
}
