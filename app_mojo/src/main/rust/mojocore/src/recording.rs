//! Per-recording timing. Independent from the game's render pacer, with no heap allocations.
//! Shared state (native-endian i64 words): fps, epoch_ns, next_slot, sample_rate,
//! PCM channels, submitted PCM frames. Only the recording worker may access it.

const SECOND: i64 = 1_000_000_000;
const INVALID: i64 = i64::MIN;

fn step(state: &mut [i64; 6], operation: i32, value: i64) -> i64 {
    let [fps, epoch, next_slot, rate, channels, samples] = *state;
    if !(1..=240).contains(&fps) || epoch < 0 || next_slot < 0
        || !(1..=192_000).contains(&rate) || !(1..=2).contains(&channels) || samples < 0 {
        return INVALID;
    }
    match operation {
        // A late producer skips elapsed slots, never queues a catch-up burst.
        0 => {
            if value < epoch { return 0; }
            let elapsed = value - epoch;
            let slot = (elapsed / SECOND).saturating_mul(fps)
                .saturating_add((elapsed % SECOND) * fps / SECOND);
            if slot < next_slot { return 0; }
            state[2] = slot.saturating_add(1);
            1
        }
        // Timestamp the current PCM packet and advance by complete sample frames.
        1 => {
            if value < 0 || value % (channels * 2) != 0 { return INVALID; }
            let timestamp = (samples / rate).saturating_mul(1_000_000)
                .saturating_add((samples % rate) * 1_000_000 / rate);
            state[5] = samples.saturating_add(value / (channels * 2));
            timestamp
        }
        // Poll until the next absolute deadline; leave time to feed audio and stop.
        2 => {
            let deadline = epoch.saturating_add((next_slot / fps).saturating_mul(SECOND))
                .saturating_add(((next_slot % fps) * SECOND + fps - 1) / fps);
            (deadline.saturating_sub(value).max(0) / 1_000).clamp(500, 5_000)
        }
        _ => INVALID,
    }
}

/// `state` is a 48-byte direct buffer. Copy unaligned words to support ARM32 too.
#[no_mangle]
pub unsafe extern "C" fn mojo_recording_step(state: *mut u8, operation: i32, value: i64) -> i64 {
    if state.is_null() { return INVALID; }
    let mut local = std::ptr::read_unaligned(state.cast::<[i64; 6]>());
    let result = step(&mut local, operation, value);
    if result != INVALID { std::ptr::write_unaligned(state.cast::<[i64; 6]>(), local); }
    result
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn stalled_capture_does_not_burst_or_drift() {
        for fps in [25, 30, 45, 60, 90, 120] {
            let mut state = [fps, 100, 0, 44_100, 2, 0];
            assert_eq!(step(&mut state, 0, 100), 1);
            assert_eq!(step(&mut state, 0, 100), 0);
            assert_eq!(step(&mut state, 0, SECOND * 3 + 100), 1);
            assert_eq!(state[2], fps * 3 + 1);
            assert_eq!(step(&mut state, 0, SECOND * 3 + 100), 0);
            let next = 100 + ((fps * 3 + 1) * SECOND + fps - 1) / fps;
            assert_eq!(step(&mut state, 0, next - 1), 0);
            assert_eq!(step(&mut state, 0, next), 1);
        }
    }

    #[test]
    fn pcm_timestamps_follow_samples_and_reject_partial_frames() {
        let mut state = [60, 0, 0, 44_100, 2, 0];
        assert_eq!(step(&mut state, 1, 176_400), 0);
        let before = state;
        assert_eq!(step(&mut state, 1, 3), INVALID);
        assert_eq!(state, before);
        assert_eq!(step(&mut state, 1, 0), 1_000_000);
        assert_eq!(state[5], 44_100);
    }

    #[test]
    fn independent_sessions_and_bounded_waits() {
        let mut a = [120, 0, 0, 44_100, 1, 0];
        let mut b = [25, 0, 0, 44_100, 2, 0];
        step(&mut a, 0, SECOND);
        assert_eq!(b[2], 0);
        assert_eq!(step(&mut a, 2, SECOND * 2), 500);
        step(&mut b, 0, 0);
        assert_eq!(step(&mut b, 2, 0), 5_000);
    }
}
