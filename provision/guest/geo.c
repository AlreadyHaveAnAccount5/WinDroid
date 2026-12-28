// The region of the user, read and set with Windows' own functions.
//   geo.exe          prints it
//   geo.exe NUMBER   sets it first (244 = United States, 45 = China, 94 = Germany)
// link: kernelbase.dll ntdll.dll
#include "test.h"
IMPORT const u16* GetCommandLineW(void);
IMPORT i32 GetUserGeoID(u32);
IMPORT int SetUserGeoID(i32);

void start(void) {
    const u16* c = GetCommandLineW();
    while (*c && *c != ' ') ++c;
    while (*c == ' ') ++c;
    say("region: %d\n", GetUserGeoID(16));
    if (*c >= '0' && *c <= '9') {
        i32 id = 0;
        for (; *c >= '0' && *c <= '9'; ++c) id = id * 10 + (*c - '0');
        say("set to %d: %d\n", id, SetUserGeoID(id));
        say("region: %d\n", GetUserGeoID(16));
    }
    ExitProcess(0);
}
