use harmonyeq::studio::{Studio, HEADER, N, OFF, PATCH, SNAPSHOT};
use std::f64::consts::TAU;

fn setting(values: &[(usize, f32)]) -> [f32; PATCH] {
    let mut p = OFF;
    p[0] = 1.;
    for &(k, v) in values {
        p[k] = v;
    }
    p
}

const FS: usize = 48000;
fn render(p: [f32; PATCH], sign: f64, tones: &[(f64, f64)], external: Option<f64>) -> (Vec<f64>, [f32; SNAPSHOT]) {
    let mut engine = Studio::new(FS as u32, 2);
    engine.set(&p);
    let mut y = Vec::new();
    let mut x = [0.; 2];
    let mut push = |v: [f64; 2]| {
        assert!(v.iter().all(|n| n.is_finite() && n.abs() < 12.));
        assert_eq!(v[0] * sign, v[1]);
        y.push(v[0]);
    };
    for i in 0..FS * 2 {
        let phase = TAU * i as f64 / FS as f64;
        let l = tones.iter().map(|(f, a)| a * (f * phase).sin()).sum::<f64>();
        x = [l, l * sign];
        let aux = [(0.2 * (external.unwrap_or(0.) * phase).sin()) as f32; 2];
        if engine.push(&mut x, if external.is_some() { &aux } else { &[] }) {
            push(x);
        }
    }
    while engine.drain_frame(&mut x) {
        push(x);
    }
    assert_eq!(y.len(), 2 * FS);
    (y, *engine.snapshot())
}
fn levels(x: &[f64], tones: &[(f64, f64)]) -> Vec<f64> {
    tones
        .iter()
        .map(|(f, a)| {
            let (mut re, mut im) = (0., 0.);
            for (i, s) in x[FS..].iter().enumerate() {
                let (sine, cosine) = (TAU * i as f64 / FS as f64 * f).sin_cos();
                re += s * cosine;
                im += s * sine;
            }
            20. * (2. * re.hypot(im) / FS as f64 / a).log10()
        })
        .collect()
}
const TRI: [(f64, f64); 3] = [(100., 0.08), (1000., 0.08), (8000., 0.08)];

#[test]
fn latency_is_independent_of_quality_and_tails_are_exact() {
    for rate in [8000, 16000, 44100, 48000, 96000, 192000, 384000] {
        for (mode, ms) in [(0, 21), (1, 2), (2, 21)] {
            for q in 0..3 {
                let mut e = Studio::new(rate, 1);
                e.set(&setting(&[(9, mode as f32), (10, q as f32)]));
                let lag = ((rate * ms + 500) / 1000) as usize;
                assert_eq!(e.latency(), lag);
                for n in [1, 31, lag, lag + 1, lag * 2 + 37] {
                    e.reset();
                    let mut y = Vec::new();
                    for i in 0..n {
                        let mut x = [(i + 1) as f64 / 100000.];
                        let ready = e.push(&mut x, &[]);
                        assert_eq!(ready, i >= lag);
                        if ready {
                            y.push(x[0]);
                        }
                    }
                    let mut x = [0.];
                    while e.drain_frame(&mut x) {
                        y.push(x[0]);
                    }
                    assert_eq!(n, y.len());
                    assert!(y.iter().enumerate().all(|(i, &s)| s == (i + 1) as f64 / 100000.));
                }
            }
        }
    }
}

#[test]
fn controls_and_stereo_energy() {
    let (a, t) = render(setting(&[(1, 50.), (2, 50.)]), 1., &TRI, None);
    assert_eq!(t[20], 2000.);
    assert_eq!(t[21], 600.);
    let (b, s) = render(setting(&[(1, 50.), (2, 50.)]), -1., &TRI, None);
    assert_eq!(a, b);
    assert_eq!(t[7], 1.);
    assert_eq!(s[7], 1.);
    assert!(t.iter().all(|v| v.is_finite()));
    let (g, _) = render(setting(&[(6, 3.)]), 1., &TRI, None);
    let gains = levels(&g, &TRI);
    println!("Gain +3: {gains:?}");
    assert!(gains.iter().all(|d| (d - 3.).abs() < 0.0001));
    for boost in [-10., 0., 10.] {
        let (x, _) = render(setting(&[(5, boost)]), 1., &TRI, None);
        let (y, _) = render(setting(&[(3, 100.), (4, -100.), (5, boost)]), 1., &TRI, None);
        assert_eq!(x, y);
        for (a, b) in [(200., 4000.), (4000., 200.), (500., 500.)] {
            let (z, _) = render(setting(&[(3, -100.), (4, 100.), (5, boost), (7, a), (8, b)]), 1., &TRI, None);
            assert!(x == z, "Boost {boost} changed when moving handles to {a}/{b} Hz");
        }
        let amounts = levels(&x, &TRI);
        println!("Boost {boost}: {amounts:?}");
        if boost != 0. {
            assert!((amounts[0] - amounts[1]) * boost as f64 > 4.);
        }
    }
    let (_, s) = render(setting(&[(1, 200.), (2, 200.)]), 0., &TRI, None);
    assert_eq!(s[15], -140.);
}

#[test]
fn sidechain_guides_but_never_leaks() {
    let p = setting(&[(1, 50.), (2, 90.), (13, 1.)]);
    let (a, _) = render(p, 1., &[], Some(3000.));
    assert!(a.iter().all(|v| *v == 0.));
    let (a, s) = render(p, 1., &TRI, Some(200.));
    let (b, _) = render(p, 1., &TRI, Some(3000.));
    assert_eq!(s[22], 1.);
    assert!(a.iter().zip(&b).any(|(x, y)| (x - y).abs() > 1e-4));
    let (_, s) = render(p, 1., &TRI, Some(0.));
    assert_eq!(s[7], 0.);
    assert_eq!(s[22], 1.);
    let (_, s) = render(p, 1., &TRI, None);
    assert_eq!(s[7], 1.);
    assert_eq!(s[22], 0.);
}

#[test]
fn recover_and_tame_respond_above_one_hundred() {
    let mask = [(590., 0.24), (739.41, 0.024)];
    let resonant = [(600., 0.02), (3000., 0.18), (8500., 0.02)];
    let mut r = vec![];
    let mut t = vec![];
    for amount in [0., 25., 50., 100., 150., 200.] {
        let a = levels(&render(setting(&[(1, amount)]), 1., &mask, None).0, &mask);
        let b = levels(&render(setting(&[(2, amount)]), 1., &resonant, None).0, &resonant);
        r.push(a[1] - a[0]);
        t.push(b[1] - (b[0] + b[2]) * 0.5);
    }
    println!("recover (739 vs 590) {r:?}, tame (3000 vs others) {t:?}");
    assert!(r.windows(2).all(|p| p[1] > p[0] + 0.01));
    assert!(t.windows(2).all(|p| p[1] < p[0] - 0.01));
}

#[test]
fn post_gain_and_ab_edits_follow_the_delayed_frames_even_in_a_short_tail() {
    for mode in [0., 1., 2.] {
        let mut e = Studio::new(48000, 1);
        e.set(&setting(&[(9, mode)]));
        let n = 75;
        for i in 0..n {
            if i == 34 {
                e.set(&setting(&[(6, -6.), (9, mode), (11, 1.)]));
            }
            assert!(!e.push(&mut [0.125], &[]));
        }
        let mut x = [0.];
        for i in 0..n {
            assert!(e.drain_frame(&mut x));
            if i < 34 {
                assert_eq!(x[0], 0.125);
            } else {
                assert!(x[0] < 0.125 && x[0] > 0.0625);
            }
        }
        assert!(!e.drain_frame(&mut x));
        assert_eq!(e.pending(), 0);
    }
}

#[test]
fn sample_peaks_are_channel_specific_and_reset_independently_of_playback() {
    let mut e = Studio::new(48000, 2);
    let mut p = setting(&[(6, 6.)]);
    e.set(&p);
    for _ in 0..2400 {
        e.push(&mut [0.2, 0.5], &[]);
    }
    let s = e.snapshot();
    assert_eq!(s[16], -140.);
    assert!((s[17] + 6.0206).abs() < 0.001);
    assert!((s[18] + 7.9794).abs() < 0.001);
    assert!((s[19] + 0.0206).abs() < 0.001);
    // Let the last loud samples travel through the FIFO before clearing.
    // A peak reaching the output after a tap must still be registered.
    for _ in 0..e.latency() {
        e.push(&mut [0.01, 0.1], &[]);
    }
    let n = e.pending();
    p[14] = 1.;
    e.set(&p);
    assert_eq!(&e.snapshot()[16..20], &[-140.; 4]);
    assert_eq!(n, e.pending());
    for _ in 0..4800 {
        e.push(&mut [0.01, 0.1], &[]);
    }
    e.set(&p);
    assert_eq!(&e.snapshot()[16..20], &[-140.; 4]);
}

#[test]
fn session_restores_local_bypass_and_mode_changes_wait_for_a_boundary() {
    let mut wet = Studio::new(44100, 1);
    let mut dry = Studio::new(44100, 1);
    for session in [0., 1., 0.] {
        for (engine, local) in [(&mut wet, 0.), (&mut dry, 1.)] {
            engine.set(&setting(&[(5, 10.), (11, local), (12, session)]));
            let before = engine.snapshot()[20];
            for i in 0..9000 {
                let mut x = [0.1 * (i as f64 * 0.37).sin()];
                engine.push(&mut x, &[]);
                assert!(x[0].is_finite());
            }
            assert!(engine.snapshot()[20] > before + 160.);
            assert_eq!(engine.snapshot()[6], if session + local > 0. { 0. } else { 1. });
            let curve = &engine.snapshot()[HEADER + N..HEADER + 2 * N];
            if session + local > 0. {
                assert_eq!(engine.snapshot()[5], 0.);
                assert!(curve.iter().all(|v| *v == 0.), "a settled bypass must show a flat EQ");
                assert_eq!(engine.snapshot()[11], 0.);
            } else {
                assert!(curve.iter().any(|v| v.abs() > 0.1));
            }
        }
    }
    wet.set(&setting(&[(9, 1.), (10, 2.)]));
    assert_eq!(wet.latency(), 926);
    assert_eq!(wet.snapshot()[3], 0.);
    wet.reset();
    assert_eq!(wet.latency(), 88);
    assert_eq!(wet.snapshot()[3], 1.);
    assert_eq!(wet.snapshot()[4], 0.);
    assert_eq!(wet.pending(), 0);
}

#[test]
fn displayed_eq_and_post_gain_agree_with_the_measured_output() {
    let e = Studio::new(FS as u32, 2);
    let bins = [6, 20, 33];
    let tones = bins.map(|i| (e.snapshot()[HEADER + i] as f64, 0.07));
    let (rendered, meters) = render(setting(&[(5, 10.), (6, 3.)]), 1., &tones, None);
    for (i, measured) in bins.into_iter().zip(levels(&rendered, &tones)) {
        let reported = (meters[HEADER + N + i] + meters[27]) as f64;
        assert!((reported - measured).abs() < 0.15, "bin={i}, reported={reported}, measured={measured}");
    }
}

#[test]
fn off_finishes_queued_frames_without_a_gain_step_or_a_second_tail() {
    let mut e = Studio::new(48000, 1);
    e.set(&setting(&[(6, 6.), (11, 1.)]));
    let mut output = Vec::new();
    for i in 0..14000 {
        if i == 2000 {
            e.set(&OFF);
        }
        let mut x = [0.25];
        if e.push(&mut x, &[]) {
            output.push(x[0]);
        }
    }
    let mut x = [0.];
    while e.drain_frame(&mut x) {
        output.push(x[0]);
    }
    assert_eq!(output.len(), 14000);
    assert!(output[..2000].iter().all(|v| (*v - 0.49881558).abs() < 1e-6));
    assert!(output.windows(2).all(|p| (p[0] - p[1]).abs() < 0.001));
    assert_eq!(*output.last().unwrap(), 0.25);
    e.reset();
    assert_eq!(e.latency(), 0);
    assert!(!e.running());
}

#[test]
fn bias_changes_area_brighten_changes_spectral_balance_and_equal_limits_close() {
    let patch = |bias, bright, a, b| setting(&[(1, 60.), (2, 65.), (3, bias), (4, bright), (7, a), (8, b)]);
    let (_, lo) = render(patch(-100., 0., 20., 20000.), 1., &TRI, None);
    let (_, hi) = render(patch(100., 0., 20., 20000.), 1., &TRI, None);
    assert!(lo[10] < hi[10] - 0.5);
    let (_, dark) = render(patch(0., -100., 20., 20000.), 1., &TRI, None);
    let (_, bright) = render(patch(0., 100., 20., 20000.), 1., &TRI, None);
    assert!(bright[11] > dark[11]);
    let (a, t) = render(patch(0., 0., 200., 4000.), 1., &TRI, None);
    let (b, u) = render(patch(0., 0., 4000., 200.), 1., &TRI, None);
    assert!(a != b);
    for i in harmonyeq::studio::HEADER + 4 * harmonyeq::studio::N..SNAPSHOT {
        assert!((t[i] + u[i] - 1.).abs() < 1e-5);
    }
    let (closed, _) = render(patch(100., 100., 500., 500.), 1., &TRI, None);
    let (flat, _) = render(setting(&[]), 1., &TRI, None);
    assert!(closed == flat);
}

#[test]
fn extreme_edits_finite_no_channel_leak_and_exact_fractional_clocks() {
    for rate in [8000, 16000, 44100, 48000, 96000, 192000, 384000] {
        let n = if rate == 44100 { rate } else { rate / 10 };
        let channels = if rate == 48000 { 8 } else { 2 };
        let mut engine = Studio::new(rate, channels);
        let mut count = 0;
        let mut frame = [0.; 8];
        for i in 0..n {
            if i % (rate / 33) == 0 {
                let sign = if i / (rate / 33) % 2 == 0 { 1. } else { -1. };
                engine.set(&setting(&[
                    (1, 200.),
                    (2, 200.),
                    (3, sign * 100.),
                    (4, -sign * 100.),
                    (5, sign * 50.),
                    (6, sign * 24.),
                    (7, 1500. + sign * 1300.),
                    (8, 1500. - sign * 1300.),
                    (9, 2.),
                ]));
            }
            frame.fill(0.);
            frame[channels - 1] = match i {
                1 => f64::NAN,
                2 => f64::INFINITY,
                3 => f64::NEG_INFINITY,
                _ => 0.3 * (TAU * 712.5 * i as f64 / rate as f64).sin(),
            };
            if engine.push(&mut frame, &[]) {
                assert!(frame[..channels - 1].iter().all(|v| *v == 0.));
                assert!(frame[channels - 1].is_finite() && frame[channels - 1].abs() < 150.);
                count += 1;
            }
        }
        while engine.drain_frame(&mut frame) {
            assert!(frame[..channels - 1].iter().all(|v| *v == 0.));
            assert!(frame[channels - 1].is_finite() && frame[channels - 1].abs() < 150.);
            count += 1;
        }
        assert_eq!(count, n);
        let s = engine.snapshot();
        assert!(s.iter().all(|v| v.is_finite()));
        assert_eq!(s[20] as u32, n * 1000 / rate);
        assert_eq!(s[21] as u32, n * 300 / rate);
    }
}

#[test]
fn inactive_stage_and_a_long_silent_tail_do_not_generate_audio() {
    let mut e = Studio::new(48000, 2);
    e.set(&OFF);
    for _ in 0..500 {
        let mut x = [0.0345, -0.041];
        assert!(e.push(&mut x, &[]));
        assert_eq!(x, [0.0345, -0.041]);
    }
    assert_eq!(e.latency(), 0);
    assert_eq!(e.snapshot()[20], 0.);
    e.set(&setting(&[(1, 200.), (2, 200.), (3, 99.), (4, 100.)]));
    for i in 0..60000 {
        let mut x = if i < 2400 { [0.3, -0.3] } else { [0., 0.] };
        if e.push(&mut x, &[]) && i > 58000 {
            assert!(x[0].abs() < 1e-8);
        }
    }
    assert_eq!(e.snapshot()[7], 0.);
    assert_eq!(&e.snapshot()[8..12], &[0.; 4]);
}

#[test]
fn resuming_from_off_does_not_restore_filter_energy_from_an_old_song() {
    let mut e = Studio::new(48000, 2);
    let active = setting(&[(1, 150.), (2, 100.), (5, 28.)]);
    e.set(&active);
    for i in 0..24000 {
        if i == 13000 {
            let mut off = active;
            off[0] = 0.;
            e.set(&off);
        }
        let x = if i < 20000 { 0.6 * (TAU * 130. * i as f64 / 48000.).cos() } else { 0. };
        e.push(&mut [x, -x], &[]);
    }
    let pending = e.pending();
    e.set(&active);
    assert_eq!(e.pending(), pending);
    let mut peak = 0f64;
    for _ in 0..9000 {
        let mut frame = [0.; 2];
        assert!(e.push(&mut frame, &[]));
        peak = peak.max(frame[0].abs());
    }
    assert_eq!(peak, 0., "old filter memory leaked after Off");
}

#[test]
fn repeated_set_calls_preserve_live_peaks() {
    let mut e = Studio::new(48000, 2);
    let mut active = setting(&[(1, 100.), (2, 100.)]);
    e.set(&active);
    for i in 0..1600 {
        let x = 0.5 * (TAU * 440. * i as f64 / 48000.).sin();
        e.push(&mut [x, x], &[]);
    }
    e.set(&active);
    let before = e.snapshot()[12..16].to_vec();
    assert!(before[0] > -20., "expected audible input peak, got {before:?}");
    for i in 0..40 {
        active[1] = 80. + (i % 5) as f32;
        e.set(&active);
    }
    let after = e.snapshot()[12..16].to_vec();
    assert_eq!(after, before, "set() decayed live peaks prematurely");
}
