use std::collections::HashMap;
use std::ffi::c_void;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Condvar, Mutex, OnceLock};
use std::time::{Duration, Instant};

use crate::hit::{hit, Hit, Rect};
use windows_sys::Win32::Foundation::{BOOL, HWND, LPARAM, LRESULT, POINT, RECT, WPARAM};
use windows_sys::Win32::Graphics::Dwm::{
    DwmExtendFrameIntoClientArea, DwmSetWindowAttribute, DWMWA_WINDOW_CORNER_PREFERENCE, DWMWCP_DONOTROUND,
    DWMWCP_ROUND, DWM_WINDOW_CORNER_PREFERENCE,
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
    GetWindowPlacement, GetWindowRect, GetWindowThreadProcessId, IsWindow, IsZoomed, PostMessageW,
    RegisterWindowMessageW, SendMessageTimeoutW, SetWindowLongPtrW, SetWindowPlacement, SetWindowPos,
    SetWindowsHookExW, UnhookWindowsHookEx, CWPSTRUCT, GA_ROOT, GWL_STYLE, HTBOTTOM, HTBOTTOMLEFT, HTBOTTOMRIGHT,
    HTCAPTION, HTCLIENT, HTLEFT, HTRIGHT, HTTOP, HTTOPLEFT, HTTOPRIGHT, HTTRANSPARENT, HWND_TOP, MINMAXINFO,
    NCCALCSIZE_PARAMS, SC_CLOSE, SC_MAXIMIZE, SC_MINIMIZE, SC_RESTORE, SMTO_ABORTIFHUNG, SMTO_NORMAL,
    SM_CXPADDEDBORDER, SM_CXSIZEFRAME, SM_CYSIZEFRAME, SWP_FRAMECHANGED, SWP_NOACTIVATE, SWP_NOMOVE, SWP_NOOWNERZORDER,
    SWP_NOSIZE, SWP_NOZORDER, WH_CALLWNDPROC, WINDOWPLACEMENT, WM_GETMINMAXINFO, WM_NCACTIVATE, WM_NCCALCSIZE,
    WM_NCDESTROY, WM_NCHITTEST, WM_SYSCOMMAND, WS_CAPTION, WS_MAXIMIZEBOX, WS_MINIMIZEBOX, WS_POPUP, WS_SYSMENU,
    WS_THICKFRAME,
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
    /// Set while the window fills its monitor (full screen): what it goes back to.
    full: Option<Restore>,
}

/// A window's style and place before it went full screen.
#[derive(Clone, Copy)]
struct Restore {
    style: u32,
    placement: WINDOWPLACEMENT,
    rect: RECT,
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

const JOB_TIMEOUT_MS: u64 = 3_000;

#[derive(Clone, Copy, PartialEq, Eq)]
enum JobState {
    Pending,
    Running,
    Done,
    Cancelled,
}

struct Job {
    state: Mutex<JobState>,
    done: Condvar,
    work: Mutex<Option<Box<dyn FnOnce() + Send + 'static>>>,
}

fn jobs() -> &'static Mutex<HashMap<usize, Arc<Job>>> {
    static JOBS: OnceLock<Mutex<HashMap<usize, Arc<Job>>>> = OnceLock::new();
    JOBS.get_or_init(|| Mutex::new(HashMap::new()))
}

fn next_job_id() -> usize {
    static NEXT_ID: AtomicUsize = AtomicUsize::new(1);
    loop {
        let id = NEXT_ID.fetch_add(1, Ordering::Relaxed);
        if id != 0 {
            return id;
        }
    }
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
            let id = cwp.lParam as usize;
            let job = jobs().lock().unwrap_or_else(|e| e.into_inner()).remove(&id);
            if let Some(job) = job {
                let should_run = {
                    let mut state = job.state.lock().unwrap_or_else(|e| e.into_inner());
                    if *state == JobState::Pending {
                        *state = JobState::Running;
                        true
                    } else {
                        false
                    }
                };
                if should_run {
                    let work = job.work.lock().unwrap_or_else(|e| e.into_inner()).take();
                    if let Some(work) = work {
                        let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(work));
                    }
                    let mut state = job.state.lock().unwrap_or_else(|e| e.into_inner());
                    *state = JobState::Done;
                    job.done.notify_all();
                }
            }
        }
    }
    CallNextHookEx(std::ptr::null_mut(), code, wparam, lparam)
}

/// Runs [f] on the thread that made [hwnd] (right here when that's this
/// thread). None if that thread doesn't answer within a few seconds.
unsafe fn on_window_thread<R: Send + 'static>(
    hwnd: HWND,
    f: impl FnOnce(HWND) -> R + Send + 'static,
) -> Option<R> {
    let thread = GetWindowThreadProcessId(hwnd, std::ptr::null_mut());
    if thread == 0 {
        return None;
    }
    if thread == GetCurrentThreadId() {
        return Some(f(hwnd));
    }
    let out: Arc<Mutex<Option<R>>> = Arc::new(Mutex::new(None));
    let out_worker = Arc::clone(&out);
    let raw_hwnd = hwnd as isize;
    let job = Arc::new(Job {
        state: Mutex::new(JobState::Pending),
        done: Condvar::new(),
        work: Mutex::new(Some(Box::new(move || {
            let value = f(raw_hwnd as HWND);
            *out_worker.lock().unwrap_or_else(|e| e.into_inner()) = Some(value);
        }))),
    });
    let id = next_job_id();
    jobs().lock().unwrap_or_else(|e| e.into_inner()).insert(id, Arc::clone(&job));
    let hook = SetWindowsHookExW(WH_CALLWNDPROC, Some(run_hook), std::ptr::null_mut(), thread);
    if hook.is_null() {
        jobs().lock().unwrap_or_else(|e| e.into_inner()).remove(&id);
        return None;
    }
    let mut result = 0usize;
    SendMessageTimeoutW(
        hwnd,
        run_message(),
        FRAME_ID,
        id as LPARAM,
        SMTO_NORMAL | SMTO_ABORTIFHUNG,
        JOB_TIMEOUT_MS as u32,
        &mut result,
    );
    UnhookWindowsHookEx(hook);
    jobs().lock().unwrap_or_else(|e| e.into_inner()).remove(&id);

    let mut state = job.state.lock().unwrap_or_else(|e| e.into_inner());
    match *state {
        JobState::Pending => {
            *state = JobState::Cancelled;
            drop(state);
            job.work.lock().unwrap_or_else(|e| e.into_inner()).take();
            None
        }
        JobState::Done => out.lock().unwrap_or_else(|e| e.into_inner()).take(),
        JobState::Running => {
            let deadline = Instant::now() + Duration::from_millis(JOB_TIMEOUT_MS);
            while *state == JobState::Running {
                let Some(remaining) = deadline.checked_duration_since(Instant::now()) else {
                    break;
                };
                let (guard, timeout) = job.done.wait_timeout(state, remaining).unwrap_or_else(|e| e.into_inner());
                state = guard;
                if timeout.timed_out() {
                    break;
                }
            }
            if *state == JobState::Done {
                out.lock().unwrap_or_else(|e| e.into_inner()).take()
            } else {
                None
            }
        }
        JobState::Cancelled => None,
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

/// Where the window goes maximized, and its monitor, in screen pixels: the
/// monitor's work area plus the sizing border that hangs over its edges
/// (WM_NCCALCSIZE then keeps the app inside the work area). Full screen,
/// maximized (again, after a minimize, say) is the whole monitor.
unsafe fn maximized(hwnd: HWND) -> Option<(RECT, RECT)> {
    let mut m: MONITORINFO = std::mem::zeroed();
    m.cbSize = std::mem::size_of::<MONITORINFO>() as u32;
    let monitor = MonitorFromWindow(hwnd, MONITOR_DEFAULTTONEAREST);
    if monitor.is_null() || GetMonitorInfoW(monitor, &mut m) == 0 {
        return None;
    }
    if is_fullscreen(hwnd) {
        return Some((m.rcMonitor, m.rcMonitor));
    }
    let (w, bx, by) = (m.rcWork, border(hwnd), border_y(hwnd));
    Some((RECT { left: w.left - bx, top: w.top - by, right: w.right + bx, bottom: w.bottom + by }, m.rcMonitor))
}

/// What the screen point in [lparam] is on the window [frame_hwnd], if we frame it.
unsafe fn hit_at(frame_hwnd: HWND, lparam: LPARAM) -> Option<Hit> {
    let frame = with_frame(frame_hwnd, |f| *f)?;
    // Full screen: no title bar to move it by, no edges to resize it by.
    if frame.full.is_some() {
        return Some(Hit::Client);
    }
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
            // A full screen window keeps the whole monitor, taskbar's place included.
            let params = &mut *(lparam as *mut NCCALCSIZE_PARAMS);
            if IsZoomed(hwnd) != 0 && !is_fullscreen(hwnd) {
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
            // here (see [maximized]).
            let result = DefSubclassProc(hwnd, msg, wparam, lparam);
            let info = &mut *(lparam as *mut MINMAXINFO);
            if let Some((r, mon)) = maximized(hwnd) {
                info.ptMaxPosition = POINT { x: r.left - mon.left, y: r.top - mon.top };
                info.ptMaxSize = POINT { x: r.right - r.left, y: r.bottom - r.top };
                info.ptMaxTrackSize.x = info.ptMaxTrackSize.x.max(info.ptMaxSize.x);
                info.ptMaxTrackSize.y = info.ptMaxTrackSize.y.max(info.ptMaxSize.y);
                // On a display smaller than the app's smallest size, the window
                // may be as small as the display: maximized and full screen fit it.
                info.ptMinTrackSize.x = info.ptMinTrackSize.x.min(info.ptMaxSize.x);
                info.ptMinTrackSize.y = info.ptMinTrackSize.y.min(info.ptMaxSize.y);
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
    on_window_thread(hwnd, |h| install_here(h)).unwrap_or(false)
}

/// [install], on the window's own thread.
unsafe fn install_here(hwnd: HWND) -> bool {
    frames().lock().unwrap_or_else(|e| e.into_inner()).entry(hwnd as isize).or_default();
    if SetWindowSubclass(hwnd, Some(frame_proc), FRAME_ID, 0) == 0 {
        frames().lock().unwrap_or_else(|e| e.into_inner()).remove(&(hwnd as isize));
        return false;
    }
    cover_children(hwnd);
    if !with_frame(hwnd, |f| f.full.is_some()).unwrap_or(false) {
        let style = GetWindowLongPtrW(hwnd, GWL_STYLE) as u32;
        let wanted = (style & !WS_POPUP) | WS_CAPTION | WS_THICKFRAME | WS_SYSMENU | WS_MINIMIZEBOX | WS_MAXIMIZEBOX;
        if wanted != style {
            SetWindowLongPtrW(hwnd, GWL_STYLE, wanted as isize);
        }
        // Rounded corners on Windows 11 (ignored before it).
        corners(hwnd, DWMWCP_ROUND);
    }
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

/// Rounded or square corners, on Windows 11 (ignored before it).
unsafe fn corners(hwnd: HWND, preference: DWM_WINDOW_CORNER_PREFERENCE) {
    DwmSetWindowAttribute(
        hwnd,
        DWMWA_WINDOW_CORNER_PREFERENCE as u32,
        &preference as *const _ as *const c_void,
        std::mem::size_of_val(&preference) as u32,
    );
}

/// Whether the window [hwnd] is in fills its monitor (see [set_fullscreen]).
///
/// # Safety
/// [hwnd] must be a window of this process.
pub unsafe fn is_fullscreen(hwnd: HWND) -> bool {
    with_frame(root(hwnd), |f| f.full.is_some()).unwrap_or(false)
}

/// Full screen (F11): the window covers its whole monitor, taskbar included,
/// with square corners, and can't be moved or resized; off, it goes back to
/// where and how it was (maximized or not). Only for a window [install] framed;
/// false if it isn't one.
///
/// # Safety
/// [hwnd] must be a window of this process.
pub unsafe fn set_fullscreen(hwnd: HWND, on: bool) -> bool {
    if hwnd.is_null() || IsWindow(hwnd) == 0 {
        return false;
    }
    let hwnd = root(hwnd);
    on_window_thread(hwnd, move |h| fullscreen_here(h, on)).unwrap_or(false)
}

/// [set_fullscreen], on the window's own thread. As Windows' own guidance
/// does it: take away the caption and sizing border, then cover the monitor;
/// coming back, the style and the saved placement are put back.
unsafe fn fullscreen_here(hwnd: HWND, on: bool) -> bool {
    let Some(full) = with_frame(hwnd, |f| f.full) else { return false };
    if on == full.is_some() {
        return true;
    }
    let keep = SWP_NOOWNERZORDER | SWP_FRAMECHANGED;
    match full {
        None => {
            let mut placement: WINDOWPLACEMENT = std::mem::zeroed();
            placement.length = std::mem::size_of::<WINDOWPLACEMENT>() as u32;
            let mut info: MONITORINFO = std::mem::zeroed();
            info.cbSize = std::mem::size_of::<MONITORINFO>() as u32;
            let mut rect: RECT = std::mem::zeroed();
            let monitor = MonitorFromWindow(hwnd, MONITOR_DEFAULTTONEAREST);
            if GetWindowPlacement(hwnd, &mut placement) == 0
                || GetWindowRect(hwnd, &mut rect) == 0
                || monitor.is_null()
                || GetMonitorInfoW(monitor, &mut info) == 0
            {
                return false;
            }
            let style = GetWindowLongPtrW(hwnd, GWL_STYLE) as u32;
            with_frame(hwnd, |f| f.full = Some(Restore { style, placement, rect }));
            SetWindowLongPtrW(hwnd, GWL_STYLE, (style & !(WS_CAPTION | WS_THICKFRAME)) as isize);
            corners(hwnd, DWMWCP_DONOTROUND);
            let m = info.rcMonitor;
            SetWindowPos(hwnd, HWND_TOP, m.left, m.top, m.right - m.left, m.bottom - m.top, keep);
        }
        Some(restore) => {
            with_frame(hwnd, |f| f.full = None);
            SetWindowLongPtrW(hwnd, GWL_STYLE, restore.style as isize);
            corners(hwnd, DWMWCP_ROUND);
            SetWindowPlacement(hwnd, &restore.placement);
            match maximized(hwnd).filter(|_| IsZoomed(hwnd) != 0) {
                // Maximized before, and still: back to the work area (an already
                // maximized window isn't moved by SetWindowPlacement).
                Some((r, _)) => SetWindowPos(
                    hwnd,
                    std::ptr::null_mut(),
                    r.left,
                    r.top,
                    r.right - r.left,
                    r.bottom - r.top,
                    keep | SWP_NOZORDER | SWP_NOACTIVATE,
                ),
                // Exactly where it was: SetWindowPlacement tidies a window that
                // doesn't fit the work area into it.
                None => {
                    let r = restore.rect;
                    SetWindowPos(
                        hwnd,
                        std::ptr::null_mut(),
                        r.left,
                        r.top,
                        r.right - r.left,
                        r.bottom - r.top,
                        keep | SWP_NOZORDER | SWP_NOACTIVATE,
                    )
                }
            };
        }
    }
    true
}

/// The title bar's height, in client pixels.
///
/// # Safety
/// [hwnd] must be a window of this process.
pub unsafe fn set_caption(hwnd: HWND, height: i32) {
    let hwnd = root(hwnd);
    with_frame(hwnd, |f| f.caption = height.max(0));
    on_window_thread(hwnd, |h| cover_children(h));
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
    if hwnd.is_null() || IsWindow(hwnd) == 0 {
        return false;
    }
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
    guard((), || {
        if let Ok(i) = usize::try_from(index) {
            unsafe { set_hole(hwnd as isize as HWND, i, Rect { left, top, right, bottom }) };
        }
    });
}

#[no_mangle]
pub extern "system" fn Java_com_harmony_desktop_NativeWindow_setFullscreen(
    _env: Env,
    _class: Class,
    hwnd: i64,
    on: BOOL,
) -> BOOL {
    guard(0, || unsafe { set_fullscreen(hwnd as isize as HWND, on != 0) } as BOOL)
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
