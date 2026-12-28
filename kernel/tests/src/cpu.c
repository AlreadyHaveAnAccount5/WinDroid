// What Windows says of the processor: no more than there is (on the VM both that are looked for: 30 AES and SHA, 31 CRC32), and
// nothing that Windows of this build does not know (from 32 on).
// link: ntdll.dll kernelbase.dll
#include "test.h"

IMPORT i32 IsProcessorFeaturePresent(u32);

void start(void) {
    say("features:");
    for (u32 i = 0; i < 64; ++i)
        if (IsProcessorFeaturePresent(i)) say(" %d", i);
    say("\n");
    ExitProcess(0);
}
