//! Where a point of the window is, for Windows: an edge, the title bar or the
//! app's own. Plain arithmetic, so it is tested everywhere.

/// A rectangle in client pixels; right and bottom are outside it.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Rect {
    pub left: i32,
    pub top: i32,
    pub right: i32,
    pub bottom: i32,
}

impl Rect {
    pub fn is_empty(&self) -> bool {
        self.right <= self.left || self.bottom <= self.top
    }

    pub fn contains(&self, x: i32, y: i32) -> bool {
        !self.is_empty() && x >= self.left && x < self.right && y >= self.top && y < self.bottom
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Hit {
    Client,
    Caption,
    Left,
    Right,
    Top,
    Bottom,
    TopLeft,
    TopRight,
    BottomLeft,
    BottomRight,
}

/// What (x, y) is, in a window [width] × [height] whose title bar is [caption]
/// high with the app's own [holes] in it. A maximized window has no edges.
#[allow(clippy::too_many_arguments)]
pub fn hit(caption: i32, holes: &[Rect], width: i32, height: i32, border: i32, maximized: bool, x: i32, y: i32) -> Hit {
    if !maximized {
        let left = x < border;
        let right = x >= width - border;
        let top = y < border;
        let bottom = y >= height - border;
        match (top, bottom, left, right) {
            (true, _, true, _) => return Hit::TopLeft,
            (true, _, _, true) => return Hit::TopRight,
            (_, true, true, _) => return Hit::BottomLeft,
            (_, true, _, true) => return Hit::BottomRight,
            (true, _, _, _) => return Hit::Top,
            (_, true, _, _) => return Hit::Bottom,
            (_, _, true, _) => return Hit::Left,
            (_, _, _, true) => return Hit::Right,
            _ => {}
        }
    }
    if y >= 0 && y < caption && !holes.iter().any(|h| h.contains(x, y)) {
        return Hit::Caption;
    }
    Hit::Client
}

#[cfg(test)]
mod tests {
    use super::*;

    const W: i32 = 1280;
    const H: i32 = 820;
    const B: i32 = 8;
    const CAPTION: i32 = 52;

    fn holes() -> [Rect; 2] {
        [
            Rect { left: 474, top: 9, right: 806, bottom: 43 },   // search
            Rect { left: 1136, top: 9, right: 1262, bottom: 43 }, // caption buttons
        ]
    }

    fn at(x: i32, y: i32, maximized: bool) -> Hit {
        hit(CAPTION, &holes(), W, H, B, maximized, x, y)
    }

    #[test]
    fn the_title_bar_moves_the_window() {
        assert_eq!(at(300, 20, false), Hit::Caption);
        assert_eq!(at(950, 51, false), Hit::Caption);
        assert_eq!(at(300, 20, true), Hit::Caption);
    }

    #[test]
    fn search_and_buttons_stay_the_apps() {
        assert_eq!(at(600, 25, false), Hit::Client);
        assert_eq!(at(1250, 25, false), Hit::Client);
        assert_eq!(at(1250, 25, true), Hit::Client);
    }

    #[test]
    fn below_the_bar_is_the_app() {
        assert_eq!(at(300, 52, false), Hit::Client);
        assert_eq!(at(640, 400, false), Hit::Client);
    }

    #[test]
    fn edges_and_corners_resize() {
        assert_eq!(at(0, 400, false), Hit::Left);
        assert_eq!(at(W - 1, 400, false), Hit::Right);
        assert_eq!(at(640, 0, false), Hit::Top);
        assert_eq!(at(640, H - 1, false), Hit::Bottom);
        assert_eq!(at(2, 2, false), Hit::TopLeft);
        assert_eq!(at(W - 2, 2, false), Hit::TopRight);
        assert_eq!(at(2, H - 2, false), Hit::BottomLeft);
        assert_eq!(at(W - 2, H - 2, false), Hit::BottomRight);
        // A hole doesn't take the edge away.
        assert_eq!(at(W - 2, 25, false), Hit::Right);
    }

    #[test]
    fn a_maximized_window_has_no_edges() {
        assert_eq!(at(0, 400, true), Hit::Client);
        assert_eq!(at(640, 0, true), Hit::Caption);
        assert_eq!(at(W - 1, H - 1, true), Hit::Client);
    }

    #[test]
    fn empty_holes_count_for_nothing() {
        let none = [Rect::default(); 8];
        assert_eq!(hit(CAPTION, &none, W, H, B, false, 600, 25), Hit::Caption);
    }
}
