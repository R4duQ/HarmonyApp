use std::cell::UnsafeCell;
use std::collections::HashMap;
use std::ffi::c_void;
use std::sync::atomic::{AtomicU8, Ordering};
use std::sync::{Mutex, OnceLock};

use crate::hit::{hit, Hit, Rect};
use windows_sys::Win32::Foundation::{BOOL, HWND, LPARAM, LRESULT, POINT, RECT, WPARAM};
use windows_sys::Win32::Graphics::Dwm::{
    DwmExtendFrameIntoClientArea, DwmSetWindowAttribute, DWMWA_WINDOW_CORNER_PREFERENCE, DWMWCP_ROUND,
};
use windows_sys::Win32::Graphics::Gdi::{
    GetMonitorInfoW, MonitorFromWindow, ScreenToClient, MONITORINFO, MONITOR_DEFAULTTONEAREST,
};
use windows_sys::Win32::System::Threading::{GetCurrentProcessId, GetCurrentThreadId};
use windows_sys::Win32::UI::Controls::MARGINS;
use windows_sys::Win32::UI::HiDpi::{GetDpiForWindow, GetSystemMetricsForDpi};
use windows_sys::Win32::UI::Shell::{DefSubclassProc, RemoveWindowSubclass, SetWindowSubclass};
use windows_sys::Win32::UI::WindowsAndMessaging::{
    CallNextHookEx, EnumChildWindows, EnumWindows, GetAncestor, GetClassNameW, GetClientRect, GetWindowLongPtrW,
    GetWindowThreadProcessId, IsWindow, IsZoomed, PostMessageW, RegisterWindowMessageW, SendMessageTimeoutW,
    SetWindowLongPtrW, SetWindowPos, SetWindowsHookExW, UnhookWindowsHookEx, CWPSTRUCT, GA_ROOT, GWL_STYLE, HTBOTTOM,
    HTBOTTOMLEFT, HTBOTTOMRIGHT, HTCAPTION, HTCLIENT, HTLEFT, HTRIGHT, HTTOP, HTTOPLEFT, HTTOPRIGHT, HTTRANSPARENT,
    MINMAXINFO, NCCALCSIZE_PARAMS, SC_CLOSE, SC_MAXIMIZE, SC_MINIMIZE, SC_RESTORE, SMTO_ABORTIFHUNG, SMTO_NORMAL,
    SM_CXPADDEDBORDER, SM_CXSIZEFRAME, SM_CYSIZEFRAME, SWP_FRAMECHANGED, SWP_NOACTIVATE, SWP_NOMOVE, SWP_NOOWNERZORDER,
    SWP_NOSIZE, SWP_NOZORDER, WH_CALLWNDPROC, WM_GETMINMAXINFO, WM_NCACTIVATE, WM_NCCALCSIZE, WM_NCDESTROY,
    WM_NCHITTEST, WM_SYSCOMMAND, WS_CAPTION, WS_MAXIMIZEBOX, WS_MINIMIZEBOX, WS_POPUP, WS_SYSMENU, WS_THICKFRAME,
};

/// The subclasses' ids: one for the window, one for the windows inside it.
const FRAME_ID: usize = 0x4841_524D; // "HARM"
const CHILD_ID: usize = 0x4841_5243; // "HARC"

/// The most holes a title bar has (search, the caption buttons, room to spare).
pub const MAX_HOLES: usize = 8;

/// What the app told us about one window: its title bar's height, and the
/// parts of the bar that are the app's own (in client pixels).
#[derive(Clone, Copy, Default)]
struct Frame {
    caption: i32,
    holes: [Rect; MAX_HOLES],
}

fn frames() -> &'static Mutex<HashMap<isize, Frame>> {
    static FRAMES: OnceLock<Mutex<HashMap<isize, Frame>>> = OnceLock::new();
    FRAMES.get_or_init(|| Mutex::new(HashMap::new()))
}

fn with_frame<R>(hwnd: HWND, f: impl FnOnce(&mut Frame) -> R) -> Option<R> {
    let mut map = frames().lock().unwrap_or_else(|e| e.into_inner());
    map.get_mut(&(hwnd as isize)).map(f)
}

fn ht(h: Hit) -> u32 {
    match h {
        Hit::Client => HTCLIENT,
        Hit::Caption => HTCAPTION,
        Hit::Left => HTLEFT,
        Hit::Right => HTRIGHT,
        Hit::Top => HTTOP,
        Hit::Bottom => HTBOTTOM,
        Hit::TopLeft => HTTOPLEFT,
        Hit::TopRight => HTTOPRIGHT,
        Hit::BottomLeft => HTBOTTOMLEFT,
        Hit::BottomRight => HTBOTTOMRIGHT,
    }
}

// Windows lets a window be subclassed only from the thread that made it, and
// AWT makes its windows on its own toolkit thread, not on the thread that
// calls us (Compose's, AWT's event thread). So the work is handed to the
// window's thread: a hook on that thread runs it when a message we send
// reaches the window.

const JOB_PENDING: u8 = 0;
const JOB_RUNNING: u8 = 1;
const JOB_DONE: u8 = 2;
const JOB_CANCELLED: u8 = 3;

struct Job<'a> {
    state: AtomicU8,
    work: UnsafeCell<Option<Box<dyn FnOnce() + 'a>>>,
}

fn run_message() -> u32 {
    static MSG: OnceLock<u32> = OnceLock::new();
    *MSG.get_or_init(|| {
        let name: Vec<u16> = "HarmonyWindow.Run".encode_utf16().chain(Some(0)).collect();
        unsafe { RegisterWindowMessageW(name.as_ptr()) }
    })
}

unsafe extern "system" fn run_hook(code: i32, wparam: WPARAM, lparam: LPARAM) -> LRESULT {
    if code >= 0 {
        let cwp = &*(lparam as *const CWPSTRUCT);
        if cwp.message == run_message() && cwp.wParam == FRAME_ID && cwp.lParam != 0 {
            let job = &*(cwp.lParam as *const Job);
            if job.state.compare_exchange(JOB_PENDING, JOB_RUNNING, Ordering::AcqRel, Ordering::Acquire).is_ok() {
                if let Some(work) = (*job.work.get()).take() {
                    work();
                }
                job.state.store(JOB_DONE, Ordering::Release);
            }
        }
    }
    CallNextHookEx(std::ptr::null_mut(), code, wparam, lparam)
}

/// Runs [f] on the thread that made [hwnd] (right here when that's this
/// thread). None if that thread doesn't answer within a few seconds.
unsafe fn on_window_thread<R>(hwnd: HWND, f: impl FnOnce() -> R) -> Option<R> {
    let thread = GetWindowThreadProcessId(hwnd, std::ptr::null_mut());
    if thread == 0 {
        return None;
    }
    if thread == GetCurrentThreadId() {
        return Some(f());
    }
    let mut out: Option<R> = None;
    let slot = &mut out as *mut Option<R>;
    let job = Box::into_raw(Box::new(Job {
        state: AtomicU8::new(JOB_PENDING),
        work: UnsafeCell::new(Some(Box::new(move || *slot = Some(f())))),
    }));
    let hook = SetWindowsHookExW(WH_CALLWNDPROC, Some(run_hook), std::ptr::null_mut(), thread);
    if hook.is_null() {
        drop(Box::from_raw(job));
        return None;
    }
    let mut result = 0usize;
    SendMessageTimeoutW(
        hwnd,
        run_message(),
        FRAME_ID,
        job as LPARAM,
        SMTO_NORMAL | SMTO_ABORTIFHUNG,
        3_000,
        &mut result,
    );
    UnhookWindowsHookEx(hook);
    match (*job).state.compare_exchange(JOB_PENDING, JOB_CANCELLED, Ordering::AcqRel, Ordering::Acquire) {
        // It never ran, and now never will: the job is left behind (a few
        // bytes) in case the hook is reading it this very moment.
        Ok(_) => None,
        Err(_) => {
            while (*job).state.load(Ordering::Acquire) != JOB_DONE {
                std::thread::sleep(std::time::Duration::from_millis(1));
            }
            drop(Box::from_raw(job));
            out
        }
    }
}

/// The top-level window [hwnd] is in (Compose hands over its drawing
/// surface, a window inside the frame).
unsafe fn root(hwnd: HWND) -> HWND {
    let r = GetAncestor(hwnd, GA_ROOT);
    if r.is_null() {
        hwnd
    } else {
        r
    }
}

/// The sizing border's thickness at the window's DPI (what Windows itself uses).
unsafe fn border(hwnd: HWND) -> i32 {
    let dpi = GetDpiForWindow(hwnd).max(96);
    GetSystemMetricsForDpi(SM_CXSIZEFRAME, dpi) + GetSystemMetricsForDpi(SM_CXPADDEDBORDER, dpi)
}

unsafe fn border_y(hwnd: HWND) -> i32 {
    let dpi = GetDpiForWindow(hwnd).max(96);
    GetSystemMetricsForDpi(SM_CYSIZEFRAME, dpi) + GetSystemMetricsForDpi(SM_CXPADDEDBORDER, dpi)
}

/// What the screen point in [lparam] is on the window [frame_hwnd], if we frame it.
unsafe fn hit_at(frame_hwnd: HWND, lparam: LPARAM) -> Option<Hit> {
    let frame = with_frame(frame_hwnd, |f| *f)?;
    let mut p = POINT { x: (lparam & 0xFFFF) as i16 as i32, y: ((lparam >> 16) & 0xFFFF) as i16 as i32 };
    ScreenToClient(frame_hwnd, &mut p);
    let mut rc: RECT = std::mem::zeroed();
    GetClientRect(frame_hwnd, &mut rc);
    let zoomed = IsZoomed(frame_hwnd) != 0;
    Some(hit(frame.caption, &frame.holes, rc.right - rc.left, rc.bottom - rc.top, border(frame_hwnd), zoomed, p.x, p.y))
}

unsafe extern "system" fn frame_proc(
    hwnd: HWND,
    msg: u32,
    wparam: WPARAM,
    lparam: LPARAM,
    _id: usize,
    _data: usize,
) -> LRESULT {
    match msg {
        WM_NCCALCSIZE if wparam != 0 => {
            // The whole window is the app's. A maximized window hangs over the
            // monitor's edges by the sizing border: keep it to the work area.
            let params = &mut *(lparam as *mut NCCALCSIZE_PARAMS);
            if IsZoomed(hwnd) != 0 {
                let r = &mut params.rgrc[0];
                let mut info: MONITORINFO = std::mem::zeroed();
                info.cbSize = std::mem::size_of::<MONITORINFO>() as u32;
                let monitor = MonitorFromWindow(hwnd, MONITOR_DEFAULTTONEAREST);
                if !monitor.is_null() && GetMonitorInfoW(monitor, &mut info) != 0 {
                    let work = info.rcWork;
                    r.left = r.left.max(work.left);
                    r.top = r.top.max(work.top);
                    r.right = r.right.min(work.right);
                    r.bottom = r.bottom.min(work.bottom);
                } else {
                    let (bx, by) = (border(hwnd), border_y(hwnd));
                    r.left += bx;
                    r.top += by;
                    r.right -= bx;
                    r.bottom -= by;
                }
            }
            0
        }
        WM_GETMINMAXINFO => {
            // AWT fills in the smallest size; Windows' maximized size is set
            // here: the monitor's work area, plus the border that hangs over
            // its edges (WM_NCCALCSIZE then keeps the app inside the work area).
            let result = DefSubclassProc(hwnd, msg, wparam, lparam);
            let info = &mut *(lparam as *mut MINMAXINFO);
            let mut m: MONITORINFO = std::mem::zeroed();
            m.cbSize = std::mem::size_of::<MONITORINFO>() as u32;
            let monitor = MonitorFromWindow(hwnd, MONITOR_DEFAULTTONEAREST);
            if !monitor.is_null() && GetMonitorInfoW(monitor, &mut m) != 0 {
                let (work, mon) = (m.rcWork, m.rcMonitor);
                let (bx, by) = (border(hwnd), border_y(hwnd));
                info.ptMaxPosition = POINT { x: work.left - mon.left - bx, y: work.top - mon.top - by };
                info.ptMaxSize = POINT { x: work.right - work.left + 2 * bx, y: work.bottom - work.top + 2 * by };
                info.ptMaxTrackSize.x = info.ptMaxTrackSize.x.max(info.ptMaxSize.x);
                info.ptMaxTrackSize.y = info.ptMaxTrackSize.y.max(info.ptMaxSize.y);
            }
            result
        }
        WM_NCHITTEST => match hit_at(hwnd, lparam) {
            Some(h) => ht(h) as LRESULT,
            None => DefSubclassProc(hwnd, msg, wparam, lparam),
        },
        // Without a visible frame, there is nothing to repaint on (de)activation;
        // letting Windows do it draws an old-style frame for a moment.
        WM_NCACTIVATE => DefSubclassProc(hwnd, msg, wparam, -1),
        WM_NCDESTROY => {
            frames().lock().unwrap_or_else(|e| e.into_inner()).remove(&(hwnd as isize));
            RemoveWindowSubclass(hwnd, Some(frame_proc), FRAME_ID);
            DefSubclassProc(hwnd, msg, wparam, lparam)
        }
        _ => DefSubclassProc(hwnd, msg, wparam, lparam),
    }
}

/// A window inside the frame (Compose's drawing surface covers it all): over
/// the title bar and the edges it lets the point through to the frame, so
/// Windows moves, snaps and resizes the window there.
unsafe extern "system" fn child_proc(
    hwnd: HWND,
    msg: u32,
    wparam: WPARAM,
    lparam: LPARAM,
    _id: usize,
    _data: usize,
) -> LRESULT {
    match msg {
        WM_NCHITTEST => match hit_at(root(hwnd), lparam) {
            Some(Hit::Client) | None => DefSubclassProc(hwnd, msg, wparam, lparam),
            Some(_) => HTTRANSPARENT as LRESULT,
        },
        WM_NCDESTROY => {
            RemoveWindowSubclass(hwnd, Some(child_proc), CHILD_ID);
            DefSubclassProc(hwnd, msg, wparam, lparam)
        }
        _ => DefSubclassProc(hwnd, msg, wparam, lparam),
    }
}

unsafe extern "system" fn subclass_child(hwnd: HWND, _: LPARAM) -> BOOL {
    SetWindowSubclass(hwnd, Some(child_proc), CHILD_ID, 0);
    1
}

/// The windows inside the frame, including any made since last time.
unsafe fn cover_children(frame_hwnd: HWND) {
    EnumChildWindows(frame_hwnd, Some(subclass_child), 0);
}

unsafe extern "system" fn awt_frame(hwnd: HWND, found: LPARAM) -> BOOL {
    let mut pid = 0u32;
    GetWindowThreadProcessId(hwnd, &mut pid);
    if pid != GetCurrentProcessId() {
        return 1;
    }
    let mut name = [0u16; 64];
    let n = GetClassNameW(hwnd, name.as_mut_ptr(), name.len() as i32);
    if n > 0 && String::from_utf16_lossy(&name[..n as usize]) == "SunAwtFrame" {
        *(found as *mut HWND) = hwnd;
        return 0;
    }
    1
}

/// This process's AWT frame (Harmony has one), when Compose has no handle to give yet.
pub fn find_frame() -> HWND {
    let mut found: HWND = std::ptr::null_mut();
    unsafe { EnumWindows(Some(awt_frame), &mut found as *mut HWND as LPARAM) };
    found
}

/// Gives the window [hwnd] is in its frame back, hidden (see the crate's
/// notes). Safe to call again; returns false if it isn't a window or can't be
/// subclassed.
///
/// # Safety
/// [hwnd] must be a window of this process.
pub unsafe fn install(hwnd: HWND) -> bool {
    if hwnd.is_null() || IsWindow(hwnd) == 0 {
        return false;
    }
    let hwnd = root(hwnd);
    on_window_thread(hwnd, || install_here(hwnd)).unwrap_or(false)
}

/// [install], on the window's own thread.
unsafe fn install_here(hwnd: HWND) -> bool {
    frames().lock().unwrap_or_else(|e| e.into_inner()).entry(hwnd as isize).or_default();
    if SetWindowSubclass(hwnd, Some(frame_proc), FRAME_ID, 0) == 0 {
        frames().lock().unwrap_or_else(|e| e.into_inner()).remove(&(hwnd as isize));
        return false;
    }
    cover_children(hwnd);
    let style = GetWindowLongPtrW(hwnd, GWL_STYLE) as u32;
    let wanted = (style & !WS_POPUP) | WS_CAPTION | WS_THICKFRAME | WS_SYSMENU | WS_MINIMIZEBOX | WS_MAXIMIZEBOX;
    if wanted != style {
        SetWindowLongPtrW(hwnd, GWL_STYLE, wanted as isize);
    }
    // Rounded corners on Windows 11 (ignored before it).
    let round = DWMWCP_ROUND;
    DwmSetWindowAttribute(
        hwnd,
        DWMWA_WINDOW_CORNER_PREFERENCE as u32,
        &round as *const _ as *const c_void,
        std::mem::size_of_val(&round) as u32,
    );
    // The system's shadow, on Windows 10 too.
    let margins = MARGINS { cxLeftWidth: 0, cxRightWidth: 0, cyTopHeight: 0, cyBottomHeight: 1 };
    DwmExtendFrameIntoClientArea(hwnd, &margins);
    SetWindowPos(
        hwnd,
        std::ptr::null_mut(),
        0,
        0,
        0,
        0,
        SWP_FRAMECHANGED | SWP_NOMOVE | SWP_NOSIZE | SWP_NOZORDER | SWP_NOOWNERZORDER | SWP_NOACTIVATE,
    );
    true
}

/// The title bar's height, in client pixels.
///
/// # Safety
/// [hwnd] must be a window of this process.
pub unsafe fn set_caption(hwnd: HWND, height: i32) {
    let hwnd = root(hwnd);
    with_frame(hwnd, |f| f.caption = height.max(0));
    on_window_thread(hwnd, || cover_children(hwnd));
}

/// A part of the title bar that is the app's own (a button, the search
/// field), in client pixels; an empty rectangle clears it.
///
/// # Safety
/// [hwnd] must be a window of this process.
pub unsafe fn set_hole(hwnd: HWND, index: usize, rect: Rect) {
    if index < MAX_HOLES {
        with_frame(root(hwnd), |f| f.holes[index] = rect);
    }
}

/// Minimize, maximize, restore or close, as Windows' own buttons do, so
/// Windows animates them.
pub const MINIMIZE: i32 = 0;
pub const MAXIMIZE: i32 = 1;
pub const RESTORE: i32 = 2;
pub const CLOSE: i32 = 3;

/// # Safety
/// [hwnd] must be a window of this process.
pub unsafe fn command(hwnd: HWND, cmd: i32) -> bool {
    let sc = match cmd {
        MINIMIZE => SC_MINIMIZE,
        MAXIMIZE => SC_MAXIMIZE,
        RESTORE => SC_RESTORE,
        CLOSE => SC_CLOSE,
        _ => return false,
    };
    PostMessageW(root(hwnd), WM_SYSCOMMAND, sc as WPARAM, 0) != 0
}

// JNI entry points for com.harmony.desktop.NativeWindow. Only primitives
// cross, so no JNIEnv is needed; a panic is caught and reported as failure.

type Env = *mut c_void;
type Class = *mut c_void;

fn guard<R>(fallback: R, f: impl FnOnce() -> R + std::panic::UnwindSafe) -> R {
    std::panic::catch_unwind(f).unwrap_or(fallback)
}

#[no_mangle]
pub extern "system" fn Java_com_harmony_desktop_NativeWindow_install(_env: Env, _class: Class, hwnd: i64) -> BOOL {
    guard(0, || unsafe { install(hwnd as isize as HWND) } as BOOL)
}

#[no_mangle]
pub extern "system" fn Java_com_harmony_desktop_NativeWindow_findFrame(_env: Env, _class: Class) -> i64 {
    guard(0, || find_frame() as isize as i64)
}

#[no_mangle]
pub extern "system" fn Java_com_harmony_desktop_NativeWindow_setCaption(
    _env: Env,
    _class: Class,
    hwnd: i64,
    height: i32,
) {
    guard((), || unsafe { set_caption(hwnd as isize as HWND, height) });
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_harmony_desktop_NativeWindow_setHole(
    _env: Env,
    _class: Class,
    hwnd: i64,
    index: i32,
    left: i32,
    top: i32,
    right: i32,
    bottom: i32,
) {
    guard((), || unsafe { set_hole(hwnd as isize as HWND, index.max(0) as usize, Rect { left, top, right, bottom }) });
}

#[no_mangle]
pub extern "system" fn Java_com_harmony_desktop_NativeWindow_command(
    _env: Env,
    _class: Class,
    hwnd: i64,
    cmd: i32,
) -> BOOL {
    guard(0, || unsafe { command(hwnd as isize as HWND, cmd) } as BOOL)
}
