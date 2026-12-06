//! A real window on Windows: what the frame does to it (CI runs this on the
//! Windows runner; elsewhere there is nothing to test).
#![cfg(windows)]

use harmonywindow::hit::Rect;
use harmonywindow::{install, is_fullscreen, set_caption, set_fullscreen, set_hole};
use windows_sys::Win32::Foundation::{HWND, LPARAM, LRESULT, POINT, RECT, WPARAM};
use windows_sys::Win32::Graphics::Gdi::{GetMonitorInfoW, MonitorFromWindow, MONITORINFO, MONITOR_DEFAULTTONEAREST};
use windows_sys::Win32::System::LibraryLoader::GetModuleHandleW;
use windows_sys::Win32::UI::WindowsAndMessaging::{
    CreateWindowExW, DefWindowProcW, DestroyWindow, DispatchMessageW, GetClientRect, GetMessageW, GetWindowLongPtrW,
    GetWindowRect, IsZoomed, PostThreadMessageW, RegisterClassW, SendMessageW, SetWindowPos, ShowWindow,
    TranslateMessage, GWL_STYLE, HTCAPTION, HTCLIENT, HTLEFT, HTTOPRIGHT, HTTRANSPARENT, MINMAXINFO, MSG,
    SWP_NOACTIVATE, SWP_NOZORDER, SW_MAXIMIZE, SW_SHOWNOACTIVATE, WM_GETMINMAXINFO, WM_NCHITTEST, WM_QUIT, WNDCLASSW,
    WS_CAPTION, WS_CHILD, WS_MAXIMIZEBOX, WS_MINIMIZEBOX, WS_POPUP, WS_THICKFRAME, WS_VISIBLE,
};

unsafe extern "system" fn proc(hwnd: HWND, msg: u32, w: WPARAM, l: LPARAM) -> LRESULT {
    DefWindowProcW(hwnd, msg, w, l)
}

fn wide(s: &str) -> Vec<u16> {
    s.encode_utf16().chain(Some(0)).collect()
}

/// Like AWT on a display smaller than the app's smallest size: a smallest
/// size bigger than the monitor.
unsafe extern "system" fn too_big(hwnd: HWND, msg: u32, w: WPARAM, l: LPARAM) -> LRESULT {
    let result = DefWindowProcW(hwnd, msg, w, l);
    if msg == WM_GETMINMAXINFO {
        let m = monitor(hwnd);
        (*(l as *mut MINMAXINFO)).ptMinTrackSize = POINT { x: m.2 - m.0 + 200, y: m.3 - m.1 + 200 };
    }
    result
}

/// An undecorated window, as AWT makes one.
unsafe fn popup() -> HWND {
    window("HarmonyWindowTest", proc)
}

unsafe fn window(name: &str, proc: unsafe extern "system" fn(HWND, u32, WPARAM, LPARAM) -> LRESULT) -> HWND {
    let class = wide(name);
    let instance = GetModuleHandleW(std::ptr::null());
    let wc =
        WNDCLASSW { lpfnWndProc: Some(proc), hInstance: instance, lpszClassName: class.as_ptr(), ..std::mem::zeroed() };
    RegisterClassW(&wc);
    let hwnd = CreateWindowExW(
        0,
        class.as_ptr(),
        class.as_ptr(),
        WS_POPUP,
        100,
        100,
        1280,
        820,
        std::ptr::null_mut(),
        std::ptr::null_mut(),
        instance,
        std::ptr::null(),
    );
    assert!(!hwnd.is_null());
    ShowWindow(hwnd, SW_SHOWNOACTIVATE);
    hwnd
}

fn at(hwnd: HWND, x: i32, y: i32) -> u32 {
    unsafe {
        let mut w: RECT = std::mem::zeroed();
        GetWindowRect(hwnd, &mut w);
        let (sx, sy) = (w.left + x, w.top + y);
        let lparam = ((sy as u32 as isize & 0xFFFF) << 16) | (sx as u32 as isize & 0xFFFF);
        SendMessageW(hwnd, WM_NCHITTEST, 0, lparam) as u32
    }
}

#[test]
fn an_undecorated_window_gets_a_hidden_frame() {
    unsafe {
        let hwnd = popup();
        assert!(install(hwnd));
        let style = GetWindowLongPtrW(hwnd, GWL_STYLE) as u32;
        assert_eq!(style & WS_POPUP, 0);
        for bit in [WS_CAPTION, WS_THICKFRAME, WS_MINIMIZEBOX, WS_MAXIMIZEBOX] {
            assert_eq!(style & bit, bit);
        }
        // The frame isn't drawn: the client area is the whole window.
        let (mut w, mut c): (RECT, RECT) = (std::mem::zeroed(), std::mem::zeroed());
        GetWindowRect(hwnd, &mut w);
        GetClientRect(hwnd, &mut c);
        assert_eq!((c.right, c.bottom), (w.right - w.left, w.bottom - w.top));

        set_caption(hwnd, 52);
        set_hole(hwnd, 0, Rect { left: 474, top: 9, right: 806, bottom: 43 });
        assert_eq!(at(hwnd, 300, 25), HTCAPTION);
        assert_eq!(at(hwnd, 600, 25), HTCLIENT);
        assert_eq!(at(hwnd, 600, 400), HTCLIENT);
        assert_eq!(at(hwnd, 1, 400), HTLEFT);
        assert_eq!(at(hwnd, 1278, 1), HTTOPRIGHT);
        assert!(install(hwnd), "installing again is harmless");
        DestroyWindow(hwnd);
    }
}

#[test]
fn a_maximized_window_stays_on_its_monitor() {
    unsafe {
        let hwnd = popup();
        assert!(install(hwnd));
        ShowWindow(hwnd, SW_MAXIMIZE);
        let mut c: RECT = std::mem::zeroed();
        GetClientRect(hwnd, &mut c);
        let mut w: RECT = std::mem::zeroed();
        GetWindowRect(hwnd, &mut w);
        // Smaller than the window by the overhang, and no edges to resize.
        assert!(c.right <= w.right - w.left && c.bottom <= w.bottom - w.top);
        assert_eq!(at(hwnd, (w.right - w.left) / 2, (w.bottom - w.top) / 2), HTCLIENT);
        DestroyWindow(hwnd);
    }
}

#[test]
fn the_drawing_surface_lets_the_title_bar_through() {
    unsafe {
        let frame = popup();
        // Compose draws in a window that fills the frame, and hands that one over.
        let class = wide("HarmonyWindowTest");
        let child = CreateWindowExW(
            0,
            class.as_ptr(),
            class.as_ptr(),
            WS_CHILD | WS_VISIBLE,
            0,
            0,
            1280,
            820,
            frame,
            std::ptr::null_mut(),
            GetModuleHandleW(std::ptr::null()),
            std::ptr::null(),
        );
        assert!(!child.is_null());
        assert!(install(child));
        assert_eq!(
            GetWindowLongPtrW(frame, GWL_STYLE) as u32 & WS_CAPTION,
            WS_CAPTION,
            "the frame, not the surface, gets the styles"
        );
        set_caption(child, 52);
        set_hole(child, 0, Rect { left: 474, top: 9, right: 806, bottom: 43 });
        assert_eq!(at(child, 300, 25) as i32, HTTRANSPARENT);
        assert_eq!(at(child, 1, 400) as i32, HTTRANSPARENT);
        assert_eq!(at(child, 600, 25), HTCLIENT);
        assert_eq!(at(child, 600, 400), HTCLIENT);
        assert_eq!(at(frame, 300, 25), HTCAPTION);
        DestroyWindow(frame);
    }
}

#[test]
fn a_window_made_on_another_thread_is_framed_too() {
    // AWT makes its windows on its own toolkit thread; Compose asks for the
    // frame from another one (AWT's event thread).
    let (tx, rx) = std::sync::mpsc::channel();
    let toolkit = std::thread::spawn(move || unsafe {
        let hwnd = popup();
        tx.send((hwnd as isize, windows_sys::Win32::System::Threading::GetCurrentThreadId())).unwrap();
        let mut msg: MSG = std::mem::zeroed();
        while GetMessageW(&mut msg, std::ptr::null_mut(), 0, 0) > 0 {
            TranslateMessage(&msg);
            DispatchMessageW(&msg);
        }
        DestroyWindow(hwnd);
    });
    let (hwnd, thread) = rx.recv().unwrap();
    let hwnd = hwnd as HWND;
    unsafe {
        assert!(install(hwnd), "framed from another thread");
        let style = GetWindowLongPtrW(hwnd, GWL_STYLE) as u32;
        assert_eq!(style & WS_POPUP, 0);
        assert_eq!(style & WS_THICKFRAME, WS_THICKFRAME);
        set_caption(hwnd, 52);
        set_hole(hwnd, 0, Rect { left: 474, top: 9, right: 806, bottom: 43 });
        assert_eq!(at(hwnd, 300, 25), HTCAPTION, "the window's own procedure answers now");
        assert_eq!(at(hwnd, 600, 25), HTCLIENT);
        assert_eq!(at(hwnd, 1, 400), HTLEFT);
        PostThreadMessageW(thread, WM_QUIT, 0, 0);
    }
    toolkit.join().unwrap();
}

fn rect(hwnd: HWND) -> (i32, i32, i32, i32) {
    unsafe {
        let mut w: RECT = std::mem::zeroed();
        GetWindowRect(hwnd, &mut w);
        (w.left, w.top, w.right, w.bottom)
    }
}

fn client(hwnd: HWND) -> (i32, i32) {
    unsafe {
        let mut c: RECT = std::mem::zeroed();
        GetClientRect(hwnd, &mut c);
        (c.right - c.left, c.bottom - c.top)
    }
}

fn monitor(hwnd: HWND) -> (i32, i32, i32, i32) {
    unsafe {
        let mut info: MONITORINFO = std::mem::zeroed();
        info.cbSize = std::mem::size_of::<MONITORINFO>() as u32;
        assert_ne!(GetMonitorInfoW(MonitorFromWindow(hwnd, MONITOR_DEFAULTTONEAREST), &mut info), 0);
        let m = info.rcMonitor;
        (m.left, m.top, m.right, m.bottom)
    }
}

#[test]
fn full_screen_covers_the_monitor_and_comes_back() {
    unsafe {
        let hwnd = popup();
        assert!(install(hwnd));
        SetWindowPos(hwnd, std::ptr::null_mut(), 120, 90, 800, 560, SWP_NOZORDER | SWP_NOACTIVATE);
        set_caption(hwnd, 52);
        set_hole(hwnd, 0, Rect { left: 474, top: 9, right: 706, bottom: 43 });
        let before = rect(hwnd);

        assert!(set_fullscreen(hwnd, true));
        assert!(is_fullscreen(hwnd));
        let m = monitor(hwnd);
        assert_eq!(rect(hwnd), m, "the whole monitor, taskbar's place included");
        assert_eq!(client(hwnd), (m.2 - m.0, m.3 - m.1), "all of it the app's");
        let style = GetWindowLongPtrW(hwnd, GWL_STYLE) as u32;
        assert_eq!(
            style & (WS_CAPTION | WS_THICKFRAME),
            0,
            "no caption or sizing border: Windows sees a full screen window"
        );
        assert_eq!(at(hwnd, 300, 25), HTCLIENT, "the title bar doesn't move it");
        assert_eq!(at(hwnd, 1, 400), HTCLIENT, "the edges don't resize it");
        assert!(set_fullscreen(hwnd, true), "asking again is harmless");

        assert!(set_fullscreen(hwnd, false));
        assert!(!is_fullscreen(hwnd));
        assert_eq!(rect(hwnd), before, "back where it was");
        let style = GetWindowLongPtrW(hwnd, GWL_STYLE) as u32;
        assert_eq!(style & (WS_CAPTION | WS_THICKFRAME), WS_CAPTION | WS_THICKFRAME);
        assert_eq!(at(hwnd, 300, 25), HTCAPTION);
        assert_eq!(at(hwnd, 1, 400), HTLEFT);
        DestroyWindow(hwnd);
    }
}

#[test]
fn full_screen_from_maximized_goes_back_to_maximized() {
    unsafe {
        let hwnd = popup();
        assert!(install(hwnd));
        ShowWindow(hwnd, SW_MAXIMIZE);
        let maximized = rect(hwnd);
        assert!(set_fullscreen(hwnd, true));
        let m = monitor(hwnd);
        assert_eq!(rect(hwnd), m);
        assert_eq!(client(hwnd), (m.2 - m.0, m.3 - m.1), "not kept to the work area any more");
        assert!(set_fullscreen(hwnd, false));
        assert_ne!(IsZoomed(hwnd), 0, "maximized again");
        assert_eq!(rect(hwnd), maximized);
        DestroyWindow(hwnd);
    }
}

#[test]
fn a_display_smaller_than_the_smallest_size_is_still_filled_exactly() {
    unsafe {
        let hwnd = window("HarmonyWindowTestTooBig", too_big);
        assert!(install(hwnd));
        let m = monitor(hwnd);
        SetWindowPos(hwnd, std::ptr::null_mut(), m.0 + 40, m.1 + 30, 600, 400, SWP_NOZORDER | SWP_NOACTIVATE);
        let before = rect(hwnd);

        assert!(set_fullscreen(hwnd, true));
        assert_eq!(rect(hwnd), m, "the monitor, not the smallest size");
        assert!(set_fullscreen(hwnd, false));
        assert_eq!(rect(hwnd), before, "exactly where it was, though it doesn't fit the work area");

        ShowWindow(hwnd, SW_MAXIMIZE);
        assert!(client(hwnd).0 <= m.2 - m.0 && client(hwnd).1 <= m.3 - m.1, "maximized fits the monitor");
        DestroyWindow(hwnd);
    }
}

#[test]
fn only_a_framed_window_goes_full_screen() {
    unsafe {
        let hwnd = popup();
        assert!(!set_fullscreen(hwnd, true));
        assert!(!is_fullscreen(hwnd));
        DestroyWindow(hwnd);
    }
}
