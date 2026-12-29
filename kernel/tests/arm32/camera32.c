// The cameras for a 32-bit program, as Windows' own Camera is one: our media source is registered for it, too, and loads, and
// the memory with the pictures is where the program can see it.
// link: kernelbase.dll combase.dll
#include "../src/test.h"

typedef struct { u32 camera, width, height, rate; } Wish;
typedef struct { u64 memory; u32 stream, reserved; } Stream;
typedef struct { u64 written; u32 state, reserved; } News;
enum { Start = 0x222208, Wait = 0x22220c, Stop = 0x222210 };

IMPORT HANDLE CreateFileW(const u16*, u32, u32, void*, u32, u32, HANDLE);
IMPORT int DeviceIoControl(HANDLE, u32, const void*, u32, void*, u32, u32*, void*);
IMPORT u32 GetFileAttributesW(const u16*);
IMPORT i32 CoInitializeEx(void*, u32);
IMPORT i32 CoCreateInstance(const GUID*, void*, u32, const GUID*, void**);

static const GUID kSource = {0x2F6A7C1D, 0x8E43, 0x4B52, {0xA0, 0xD9, 0x61, 0xC3, 0x5E, 0x7B, 0x9F, 0x24}};
static const GUID kMediaSource = {0x279A808D, 0xAEC7, 0x40C8, {0x9C, 0x6B, 0xA6, 0xB4, 0x92, 0xC7, 0x8A, 0x66}};

static u32 ask(HANDLE h, u32 what, const void* in, u32 in_size, void* out, u32 out_size) {
    u32 n;
    return DeviceIoControl(h, what, in, in_size, out, out_size, &n, 0) ? 0 : GetLastError();
}

void start(void) {
    if (GetFileAttributesW(u"C:\\Windows\\System32\\pntcamera.dll") == ~0u) { say("skipped: no 32-bit pntcamera.dll\n"); ExitProcess(0); }
    void* source = 0;
    CoInitializeEx(0, 0);
    say("our media source: %x\n", CoCreateInstance(&kSource, 0, 1, &kMediaSource, &source));

    HANDLE h = CreateFileW(u"\\\\.\\PntCamera", 0xC0000000, 3, 0, 3, 0, 0);
    for (u32 camera = 0; camera < 2; ++camera) {
        const Wish w = {camera, 640, 480, 30};
        Stream s = {0};
        const u32 e = ask(h, Start, &w, sizeof w, &s, sizeof s);
        say("camera %d: error %d, its memory: %s\n", camera, e, s.memory && s.memory >> 32 == 0 ? "in reach" : "OUT OF REACH");
        if (e || !s.memory || s.memory >> 32) continue;
        const u8* m = (const u8*)(u32)s.memory;
        News n = {0};
        u64 seen = *(const volatile u64*)(m + 64);
        int good = 0;
        for (int i = 0; i < 50 && good < 10; ++i) {
            if (ask(h, Wait, &seen, 8, &n, sizeof n)) break;
            if (n.written > seen) seen = n.written, ++good;
        }
        // The middle of the upper left quarter: Y, U, V.
        const u8* y = m + 4096 + ((u32)seen & 3) * (4 << 20);
        const u8* uv = y + 640 * 480 + 60 * 640 + 160;
        say("  %d pictures; %d %d %d\n", good, y[120 * 640 + 160], uv[0], uv[1]);
        ask(h, Stop, 0, 0, 0, 0);
    }
    ExitProcess(0);
}
