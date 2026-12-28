// Asks the package manager of the phone (pacmanserver, through its COM interface) which applications are installed.
//   apps.exe          one line for each: product id, state, version, task to start, title, folder
// The interfaces are those of the Windows SDK (PhoneAppManagement); the order of their methods is that of the public
// windows-rs crate, whose method counts are those of the proxies in this system's PacManClient.dll (21, 4, 58, 24).
// Result: 0, or 1 if the service did not answer.
// link: kernelbase.dll combase.dll ntdll.dll oleaut32.dll
#include "test.h"
IMPORT i32 CoInitializeEx(void*, u32);
IMPORT i32 CoCreateInstance(const GUID*, void*, u32, const GUID*, void**);
IMPORT void SysFreeString(u16*);

typedef struct { i32 type; union { i32 number; GUID id; } what; } Filter;
typedef void** Object;  // a pointer to an interface: a pointer to its methods
#define CALL(o, n, ...) (((i32(*)(void*, __VA_ARGS__))(*(void***)(o))[n]))
#define RELEASE(o) ((u32(*)(void*))(*(void***)(o))[2])(o)

static const GUID kService = {0x818D037A, 0x8A94, 0x41C9, {0xB4, 0xDC, 0x62, 0x28, 0xAF, 0x3B, 0xC0, 0x3F}};
static const GUID kEnumeration = {0x698D57C2, 0x292D, 0x4CF3, {0xB7, 0x3C, 0xD9, 0x5A, 0x69, 0x22, 0xED, 0x9A}};
enum { kAllApplications = 3, kAllTasks = 5, kNext = 3 };
enum { kProductId = 3, kDefaultTask = 6, kTitle = 7, kState = 11, kInstallPath = 18, kVersion = 24 };

static void text(Object o, int method, const char* before) {
    u16* s = 0;
    const i32 r = CALL(o, method, u16**)(o, &s);
    if (r < 0) say("%s(%x)", before, r);
    else say("%s%S", before, s);
    if (s) SysFreeString(s);
}

static void hex(u32 v, int digits) {
    char b[8];
    for (int i = digits; i--; v >>= 4) b[i] = "0123456789ABCDEF"[v & 15];
    put(b, digits);
}

static void id(const GUID* g) {
    hex(g->a, 8), put("-", 1), hex(g->b, 4), put("-", 1), hex(g->c, 4), put("-", 1);
    for (int i = 0; i < 8; ++i) {
        if (i == 2) put("-", 1);
        hex(g->d[i], 2);
    }
}

static int applications(Object manager, i32 filter) {
    Object list = 0, app;
    Filter all = {filter};
    i32 r = CALL(manager, kAllApplications, Object*, Filter)(manager, &list, all);
    if (r < 0) {
        say("filter %d: error %x\n", filter, r);
        return -1;
    }
    int count = 0;
    for (; app = 0, (r = CALL(list, kNext, Object*)(list, &app)) == 0 && app; ++count) {
        GUID product = {0};
        i32 state = -1;
        CALL(app, kProductId, GUID*)(app, &product);
        CALL(app, kState, i32*)(app, &state);
        id(&product);
        say("\t%d", state);
        text(app, kVersion, "\t");
        text(app, kDefaultTask, "\t");
        text(app, kTitle, "\t");
        text(app, kInstallPath, "\t");
        say("\n");
        RELEASE(app);
    }
    say("filter %d: %d applications, the last answer was %x\n", filter, count, r);
    RELEASE(list);
    return count;
}

static int tasks(Object manager) {
    Object list = 0, task;
    Filter all = {12};  // PM_TASK_FILTER_APP_ALL
    if (CALL(manager, kAllTasks, Object*, Filter)(manager, &list, all) < 0) return -1;
    int count = 0;
    for (; task = 0, CALL(list, kNext, Object*)(list, &task) == 0 && task; ++count) RELEASE(task);
    RELEASE(list);
    return count;
}

void start(void) {
    i32 r = CoInitializeEx(0, 0);
    Object manager = 0;
    if (r >= 0) r = CoCreateInstance(&kService, 0, 4 /* CLSCTX_LOCAL_SERVER */, &kEnumeration, (void**)&manager);
    if (r < 0) {
        say("the package manager does not answer: %x\n", r);
        ExitProcess(1);
    }
    const int n = applications(manager, 6);  // PM_APP_FILTER_ALL_INCLUDE_MODERN
    applications(manager, 0);                // PM_APP_FILTER_ALL
    say("tasks: %d\n", tasks(manager));
    RELEASE(manager);
    ExitProcess(n < 0);
}
