//! Gives the pictures of the phone's cameras to Windows.
//!
//! The app has Android's camera (Camera.kt). Each of its pictures is copied here, once, into the memory that the kernel
//! shares with it (`places`), from where our media source in the Windows program takes it. Nothing else is done with one.

pub mod places;
pub mod planes;

#[cfg(target_os = "android")]
#[allow(improper_ctypes_definitions)]
mod android {
    use super::places::{Places, SIZE};
    use super::planes::{Planes, Range};
    use std::ffi::{c_int, c_long, c_void};
    use std::ptr::null_mut;

    type Env = *mut *const [*const c_void; 233];
    /// Their numbers in JNI's table of functions, which never change.
    const GET_DIRECT_BUFFER_ADDRESS: usize = 230;
    const GET_DIRECT_BUFFER_CAPACITY: usize = 231;

    extern "C" {
        fn mmap(at: *mut c_void, n: usize, prot: c_int, flags: c_int, fd: c_int, from: i64) -> *mut c_void;
        fn munmap(at: *mut c_void, n: usize) -> c_int;
        fn madvise(at: *mut c_void, n: usize, what: c_int) -> c_int;
        fn lseek(fd: c_int, to: i64, from: c_int) -> i64;
        fn close(fd: c_int) -> c_int;
        fn fcntl(fd: c_int, what: c_int, ...) -> c_int;
        fn syscall(n: c_long, ...) -> c_long;
    }

    /// `Pictures.open(fd): Long`: takes the descriptor; 0 if it is not the memory it should be.
    #[no_mangle]
    unsafe extern "system" fn Java_run_w10m_app_Pictures_open(_: Env, _: *mut c_void, fd: c_int) -> i64 {
        // Memory that ends too early, now or later, would end the app with a signal.
        const GET_SEALS: c_int = 1034;
        const SHRINK: c_int = 2;
        let whole = lseek(fd, 0, 2) >= SIZE as i64 && fcntl(fd, GET_SEALS) & (1 << 31 | SHRINK) == SHRINK;
        let memory = if whole { mmap(null_mut(), SIZE, 3, 1, fd, 0) } else { usize::MAX as *mut c_void };
        close(fd);
        if memory as usize == usize::MAX {
            return 0;
        }
        if Places::new(memory as *mut u8).is_none() {
            munmap(memory, SIZE);
            return 0;
        }
        memory as i64
    }

    #[no_mangle]
    unsafe extern "system" fn Java_run_w10m_app_Pictures_close(_: Env, _: *mut c_void, memory: i64) {
        munmap(memory as *mut c_void, SIZE);
    }

    /// `Pictures.clear(memory)`: a stream is over, none of its pictures stays.
    #[no_mangle]
    unsafe extern "system" fn Java_run_w10m_app_Pictures_clear(_: Env, _: *mut c_void, memory: i64) {
        const REMOVE: c_int = 9;
        let (at, n) = super::places::PICTURES;
        madvise((memory as usize + at) as *mut c_void, n, REMOVE);
    }

    /// `Pictures.put(memory, stream, ns, width, height, y, u, v, row of y, row of u and v, step of u and v, full): Boolean`:
    /// an Image in YUV_420_888. false if it does not hold what it says.
    #[no_mangle]
    unsafe extern "system" fn Java_run_w10m_app_Pictures_put(
        env: Env, _: *mut c_void, memory: i64, stream: c_int, ns: i64, width: c_int, height: c_int, y: *mut c_void, u: *mut c_void, v: *mut c_void,
        y_row: c_int, uv_row: c_int, uv_step: c_int, full: u8,
    ) -> u8 {
        let address: extern "system" fn(Env, *mut c_void) -> *const u8 = std::mem::transmute((**env)[GET_DIRECT_BUFFER_ADDRESS]);
        let capacity: extern "system" fn(Env, *mut c_void) -> i64 = std::mem::transmute((**env)[GET_DIRECT_BUFFER_CAPACITY]);
        let plane = |b: *mut c_void| {
            let (at, n) = (address(env, b), capacity(env, b));
            (!at.is_null() && n > 0).then(|| std::slice::from_raw_parts(at, n as usize))
        };
        let (Some(y), Some(u), Some(v)) = (plane(y), plane(u), plane(v)) else { return 0 };
        let range = if full != 0 { Range::Full } else { Range::Limited };
        let Some(planes) = Planes::new(width, height, y, u, v, y_row, uv_row, uv_step, range) else { return 0 };
        let Some(places) = Places::new(memory as *mut u8) else { return 0 };
        if !places.put(stream as u32, ns as u64 / 100, width as u32, height as u32, |to| planes.copy(to)) {
            return 0;
        }
        const FUTEX: c_long = 98;
        syscall(FUTEX, places.turn().as_ptr(), 1, i32::MAX, null_mut::<i64>(), null_mut::<u32>(), 0);
        1
    }
}
