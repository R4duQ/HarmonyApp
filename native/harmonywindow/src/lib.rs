//! Harmony for Windows' window frame.
//!
//! Harmony draws its own title bar, so the window used to have no system frame
//! at all: square corners, no shadow, and none of Windows' own animations
//! (opening, minimizing, maximizing, restoring) or Snap. This gives the window
//! its frame back and then hides it:
//!
//! - the window gets the styles of an ordinary window (caption, sizing border,
//!   minimize and maximize boxes), which is what Windows animates and snaps;
//! - `WM_NCCALCSIZE` gives the whole window to the app, so none of that frame is
//!   drawn (a maximized window is kept inside the monitor's work area, so the
//!   taskbar stays visible and nothing is cut off at the edges);
//! - `WM_NCHITTEST` tells Windows where the edges (resize) and the title bar
//!   (move, double-click to maximize, Snap, the system menu) are. The title bar's
//!   buttons and search field are "holes", reported by the app, that stay the
//!   app's own;
//! - on Windows 11, the corners are rounded and the shadow is the system's;
//! - full screen (F11) takes the caption and sizing border away and covers the
//!   whole monitor, taskbar included; leaving it puts the window back.
//!
//! The Kotlin side is `com.harmony.desktop.NativeWindow`. On other systems
//! this library is empty.

pub mod hit;

#[cfg(windows)]
mod frame;

#[cfg(windows)]
pub use frame::*;
