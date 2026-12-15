use std::cell::Cell;
use std::sync::atomic::{AtomicU32, Ordering};
use std::time::{Duration, Instant};

static PERIOD_NS: AtomicU32 = AtomicU32::new(0);

#[no_mangle]
pub extern "C" fn mojo_pacer_active() -> i32 {
    i32::from(PERIOD_NS.load(Ordering::Relaxed) != 0)
}

#[derive(Clone, Copy)]
struct Frame {
    surface: usize,
    period: Duration,
    deadline: Instant,
}

thread_local! {
    static LAST: Cell<Option<Frame>> = const { Cell::new(None) };
}

fn period_ns(fps: i32, hz: f32) -> u32 {
    if !(1..=240).contains(&fps) || !hz.is_finite() || hz < 1.0 { return 0; }
    (1_000_000_000.0 / f64::from(hz.min(fps as f32))).round() as u32
}

#[no_mangle]
pub extern "C" fn mojo_pacer_config(fps: i32, hz: f32) {
    PERIOD_NS.store(period_ns(fps, hz), Ordering::Relaxed);
}

fn schedule(last: Option<Frame>, surface: usize, period: Duration, now: Instant) -> Frame {
    let deadline = match last {
        Some(prev) if prev.surface == surface && prev.period == period => {
            // Rebase after a slow frame instead of submitting a burst to catch up.
            (prev.deadline + period).max(now)
        }
        _ => now,
    };
    Frame { surface, period, deadline }
}

#[no_mangle]
pub extern "C" fn mojo_pacer_wait(surface: usize) {
    let ns = PERIOD_NS.load(Ordering::Relaxed);
    if ns == 0 || surface == 0 { return; }
    LAST.with(|last| {
        let frame = schedule(last.get(), surface, Duration::from_nanos(ns.into()), Instant::now());
        last.set(Some(frame));
        let delay = frame.deadline.saturating_duration_since(Instant::now());
        if !delay.is_zero() { std::thread::sleep(delay); }
    });
}

#[test]
fn limits_and_display_rate() {
    assert_eq!(period_ns(0, 60.), 0);
    assert_eq!(period_ns(120, 60.), 16_666_667);
    assert_eq!(period_ns(30, 90.), 33_333_333);
}

#[test]
fn rebase_when_late_or_surface_changes() {
    let now = Instant::now();
    let period = Duration::from_millis(20);
    let last = Some(schedule(None, 1, period, now));
    assert_eq!(schedule(last, 1, period, now).deadline, now + period);
    assert_eq!(schedule(last, 2, period, now).deadline, now);
    let late = now + period * 3;
    assert_eq!(schedule(last, 1, period, late).deadline, late);
}
