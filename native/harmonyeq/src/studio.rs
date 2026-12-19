//! Clarity Studio. Streaming auditory bands, a linked corrective EQ and a real
//! sample queue for lookahead. Used by both the Android EQ and Windows JNI.
//! No FFT downsampling: all analysis and filtering run at the source rate.
use crate::clarity::{ear_db, quiet_db, upper_slope};
use crate::design::{
    design_band_pass, design_high_pass, design_high_shelf, design_low_shelf, design_peaking, Biquad, PI,
};
use crate::MAX_CHANNELS;
use std::sync::atomic::{AtomicU32, Ordering};

pub const N: usize = 40;
pub const PATCH: usize = 16;
pub const HEADER: usize = 28;
pub const SNAPSHOT: usize = HEADER + N * 5;
type Spectrum = [f64; N];

/// Single writer per snapshot. Only the settings writer may contend with
/// another control thread. The audio reader tries once and keeps its last
/// coherent value when an editor is busy. The meter writer never waits.
pub struct Exchange<const LEN: usize> {
    stamp: AtomicU32,
    data: [AtomicU32; LEN],
}
impl<const LEN: usize> Exchange<LEN> {
    pub fn new(values: [f32; LEN]) -> Self {
        Self { stamp: AtomicU32::new(0), data: values.map(|f| AtomicU32::new(f.to_bits())) }
    }
    pub fn version(&self) -> u32 {
        self.stamp.load(Ordering::Acquire)
    }
    pub fn write(&self, values: &[f32; LEN]) -> bool {
        let start = self.version();
        if start & 1 != 0
            || self.stamp.compare_exchange(start, start.wrapping_add(1), Ordering::AcqRel, Ordering::Relaxed).is_err()
        {
            return false;
        }
        for (slot, v) in self.data.iter().zip(values) {
            slot.store(v.to_bits(), Ordering::Relaxed);
        }
        self.stamp.store(start.wrapping_add(2), Ordering::Release);
        true
    }
    pub fn read(&self) -> Option<(u32, [f32; LEN])> {
        let start = self.version();
        if start & 1 != 0 {
            return None;
        }
        let values = std::array::from_fn(|i| f32::from_bits(self.data[i].load(Ordering::Relaxed)));
        std::sync::atomic::fence(Ordering::Acquire);
        (self.stamp.load(Ordering::Relaxed) == start).then_some((start, values))
    }
}

pub const OFF: [f32; PATCH] = [0., 0., 0., 0., 0., 0., 0., 20., 20000., 0., 0., 0., 0., 0., 0., 30.];

#[derive(Debug, Clone, Copy)]
struct Settings {
    enabled: bool,
    recover: f64,
    tame: f64,
    bias: f64,
    brighten: f64,
    boost: f64,
    gain: f64,
    a: f64,
    b: f64,
    mode: usize,
    quality: usize,
    bypass: bool,
    session: bool,
    side: bool,
    reset: u32,
    hz: u32,
}
impl Settings {
    fn parse(p: &[f32; PATCH]) -> Self {
        let v = |i: usize, lo: f32, hi: f32| if p[i].is_finite() { p[i].clamp(lo, hi) as f64 } else { OFF[i] as f64 };
        Self {
            enabled: v(0, 0., 1.) > 0.5,
            recover: v(1, 0., 200.) / 100.,
            tame: v(2, 0., 200.) / 100.,
            bias: v(3, -100., 100.) / 100.,
            brighten: v(4, -100., 100.) / 100.,
            boost: v(5, -50., 50.),
            gain: v(6, -24., 24.),
            a: v(7, 20., 20000.),
            b: v(8, 20., 20000.),
            mode: v(9, 0., 2.) as usize,
            quality: v(10, 0., 2.) as usize,
            bypass: v(11, 0., 1.) > 0.5,
            session: v(12, 0., 1.) > 0.5,
            side: v(13, 0., 1.) > 0.5,
            reset: v(14, 0., 16_777_215.) as u32,
            hz: v(15, 10., 60.) as u32,
        }
    }
    fn adaptive(self) -> bool {
        self.recover > 0. || self.tame > 0.
    }
}

fn smooth(x: f64) -> f64 {
    let a = x.clamp(0., 1.);
    a * a * (3. - 2. * a)
}
fn db(power: f64) -> f64 {
    10. * power.max(1e-14).log10()
}
fn gain(db: f64) -> f64 {
    10f64.powf(db / 20.)
}
fn valid(x: f64) -> f64 {
    if x.is_finite() {
        x.clamp(-16., 16.)
    } else {
        0.
    }
}
fn mask(p: Settings, hz: f64) -> f64 {
    // Smooth only the inner edges. Outermost handles do not trim the spectrum.
    let low = p.a.min(p.b);
    let high = p.a.max(p.b);
    let above = if low <= 20. { 1. } else { smooth(0.5 + (hz / low).log2() * 2.) };
    let below = if high >= 20000. { 1. } else { smooth(0.5 + (high / hz).log2() * 2.) };
    let inner = above * below;
    if p.a > p.b {
        1. - inner
    } else if p.a == p.b {
        0.
    } else {
        inner
    }
}

/// Squared magnitude on the unit circle, evaluated at this running bank's
/// actual coefficients. This includes the shoulders of neighbouring filters.
fn power_at(b: Biquad, c: f64) -> f64 {
    let square = |u: f64, v: f64, w: f64| ((u + w) * c + v).powi(2) + (u - w).powi(2) * (1. - c * c);
    square(b.b0, b.b1, b.b2) / square(1., b.a1, b.a2).max(1e-30)
}

/// Response of the actual dry/wet blend, before the independent Gain trim.
/// A crossfade sums complex responses, not their magnitudes. Only transitions
/// need phase information, so the two steady paths remain inexpensive.
fn applied_power(bank: &[Band], c: f64, mix: f64, factor: f64) -> f64 {
    if mix == 0. {
        return 1.;
    }
    if mix == 1. {
        return bank.iter().fold(factor * factor, |acc, b| acc * power_at(b.filter, c));
    }
    let s = (1. - c * c).max(0.).sqrt();
    let (mut re, mut im) = (1., 0.);
    for band in bank {
        let b = band.filter;
        let nr = (b.b0 + b.b2) * c + b.b1;
        let ni = (b.b0 - b.b2) * s;
        let dr = (1. + b.a2) * c + b.a1;
        let di = (1. - b.a2) * s;
        let scale = 1. / (dr * dr + di * di).max(1e-30);
        let br = (nr * dr + ni * di) * scale;
        let bi = (ni * dr - nr * di) * scale;
        (re, im) = (re * br - im * bi, re * bi + im * br);
    }
    (1. - mix + mix * factor * re).powi(2) + (mix * factor * im).powi(2)
}

#[derive(Clone, Copy, Default)]
struct Band {
    hz: f64,
    cos: f64,
    q: f64,
    ear: f64,
    threshold: f64,
    tilt: f64,
    loudness_curve: f64,
    analysis: Biquad,
    filter: Biquad,
    target: Biquad,
    // Sidechain is mono or stereo. Other layouts keep separate energy states.
    states: [[[f64; 2]; 4]; MAX_CHANNELS],
    eq_state: [[f64; 2]; MAX_CHANNELS],
    power: f64,
    integrated: f64,
    history: f64,
    active: f64,
    smoothed: f64,
    tone: f64,
    requested: f64,
}
impl Band {
    fn design(&self, i: usize, rate: f64, d: f64) -> Biquad {
        if i == 0 {
            design_low_shelf(rate, self.hz * 1.35, d, 0.707)
        } else if i == N - 1 {
            design_high_shelf(rate, self.hz * 0.95, d, 0.707)
        } else {
            design_peaking(rate, self.hz, d, self.q)
        }
    }
}

/// Output controls travel with the corresponding dry frame. Lookahead lets
/// the analysis anticipate attacks, but must never advance a Gain or A/B edit.
#[derive(Clone, Copy, Default)]
struct Trim {
    gain: f64,
    enabled: bool,
    wet: bool,
}

/// Estimate the change in weighted *main* power, including with an external
/// analysis source. These filters approximate the playback weighting. They
/// are not used to report absolute loudness. Gain never enters this loop.
struct LevelMatch {
    filters: [Biquad; 2],
    states: [[[[f64; 2]; 2]; MAX_CHANNELS]; 2],
    power: [f64; 2],
    alpha: f64,
    elapsed: usize,
}

impl LevelMatch {
    fn new(rate: f64) -> Self {
        Self {
            filters: [design_high_shelf(rate, 1680., 4., 0.707), design_high_pass(rate, 38., 0.5)],
            states: Default::default(),
            power: [0.; 2],
            alpha: 1. - (-1. / (0.32 * rate)).exp(),
            elapsed: 0,
        }
    }

    fn clear(&mut self) {
        self.states = Default::default();
        self.power = [0.; 2];
        self.elapsed = 0;
    }

    #[inline]
    fn accumulate(&mut self, channel: usize, dry: f64, wet: f64, sums: &mut [f64; 2]) {
        for (i, sample) in [dry, wet].into_iter().enumerate() {
            let state = &mut self.states[i][channel];
            let y = self.filters[0].run(&mut state[0], sample);
            let y = self.filters[1].run(&mut state[1], y);
            sums[i] += y * y;
        }
    }

    fn update(&mut self, sums: [f64; 2]) {
        for (p, x) in self.power.iter_mut().zip(sums) {
            *p += self.alpha * (x - *p);
        }
        self.elapsed = self.elapsed.saturating_add(1);
    }

    fn corrected(&self, estimate: f64, rate: u32) -> f64 {
        // Use the predictive estimate on attack. Gradually give the measured
        // change more weight once a representative audio window is available.
        let weight =
            smooth((self.elapsed as f64 / rate as f64 - 0.04) / 0.36) * smooth((db(self.power[0]) + 72.) / 16.);
        let actual = (db(self.power[0]) - db(self.power[1])).clamp(-10., 10.);
        estimate + 0.88 * weight * (actual - estimate).clamp(-4., 4.)
    }
}

/// A block can start or end anywhere. Each accepted frame either returns
/// immediately or is accounted for by pending(), including very short tracks.
pub struct Studio {
    rate: u32,
    channels: usize,
    params: Settings,
    mode: usize,
    quality: usize,
    depth: usize,
    delay: Box<[f64]>,
    trims: Box<[Trim]>,
    latency: usize,
    head: usize,
    pending: usize,
    started: bool,
    bank: Box<[Band]>,
    overlap: Box<[Spectrum]>,
    range: Spectrum,
    tonal: Spectrum,
    model_clock: u32,
    eq_clock: u32,
    report_clock: u32,
    period_frames: u32,
    analyses: u64,
    decisions: u64,
    since_reset: u64,
    display: [f32; SNAPSHOT],
    time_alpha: f64,
    glide: f64,
    wet: f64,
    offset: f64,
    match_db: f64,
    measured: LevelMatch,
    out_gain: f64,
    dry_gain: f64,
    trim: Trim,
    live_peak: [f64; 4],
    held: [f64; 4],
    activity: bool,
    aux_active: bool,
    pub dirty: bool,
}

impl Studio {
    pub fn new(rate: u32, channels: usize) -> Self {
        assert!((8000..=384000).contains(&rate) && (1..=MAX_CHANNELS).contains(&channels));
        let fs = rate as f64;
        let mut bank = vec![Band::default(); N].into_boxed_slice();
        let top = 20000f64.min(fs * 0.449);
        let step = (((1. + 0.00437 * top) / (1. + 0.00437 * 20.)).ln()) / (N - 1) as f64;
        for (i, b) in bank.iter_mut().enumerate() {
            let hz = ((step * i as f64).exp() * (1. + 0.00437 * 20.) - 1.) / 0.00437;
            let w = 2. * PI * hz / fs;
            b.hz = hz;
            b.cos = w.cos();
            b.q = ((w.sin() / w) * hz / ((hz + 1. / 0.00437) * step) * 0.92).clamp(0.42, 12.);
            b.ear = ear_db(hz as f32) as f64;
            b.threshold = (quiet_db(hz as f32) as f64 - 92.).clamp(-92., -40.);
            b.tilt = ((hz / 1050.).log2() * 0.32).tanh();
            // Differential equal-loudness approximation, mutually anchored
            // near 1 kHz. No inference of physical playback SPL from dBFS.
            b.loudness_curve = 0.36 / (1. + (hz / 165.).powf(1.42)) + 0.075 / (1. + (8500. / hz).powi(2)) - 0.023;
        }
        let mut overlap = vec![[0.; N]; N].into_boxed_slice();
        for (j, b) in bank.iter().enumerate() {
            let probe = b.design(j, fs, 1.);
            for i in 0..N {
                overlap[i][j] = db(power_at(probe, bank[i].cos));
            }
        }
        let mut s = Self {
            rate,
            channels,
            params: Settings::parse(&OFF),
            mode: 0,
            quality: 0,
            depth: 2,
            delay: vec![0.; (rate as usize * 21 / 1000 + 2) * channels].into_boxed_slice(),
            trims: vec![Trim::default(); rate as usize * 21 / 1000 + 2].into_boxed_slice(),
            latency: 0,
            head: 0,
            pending: 0,
            started: false,
            bank,
            overlap,
            range: [1.; N],
            tonal: [0.; N],
            model_clock: 0,
            eq_clock: 0,
            report_clock: 0,
            period_frames: 0,
            analyses: 0,
            decisions: 0,
            since_reset: 0,
            display: [0.; SNAPSHOT],
            time_alpha: 1. - (-1. / (0.006 * fs)).exp(),
            glide: 1. - (-1. / (0.0016 * fs)).exp(),
            wet: 0.,
            offset: 0.,
            match_db: 0.,
            measured: LevelMatch::new(fs),
            out_gain: 1.,
            dry_gain: 1.,
            trim: Trim { gain: 1., enabled: false, wet: false },
            live_peak: [0.; 4],
            held: [0.; 4],
            activity: false,
            aux_active: false,
            dirty: false,
        };
        s.reset();
        s
    }

    pub fn latency(&self) -> usize {
        self.latency
    }
    pub fn pending(&self) -> usize {
        self.pending
    }
    pub fn snapshot(&self) -> &[f32; SNAPSHOT] {
        &self.display
    }
    pub fn running(&self) -> bool {
        self.params.enabled || self.wet > 0. || self.pending > 0
    }
    pub fn session_bypassed(&self) -> bool {
        self.params.session
    }
    pub fn reset(&mut self) {
        self.started = false;
        self.head = 0;
        self.pending = 0;
        self.latency = 0;
        self.delay.fill(0.);
        self.held = [0.; 4];
        self.live_peak = [0.; 4];
        self.wet = 0.;
        self.model_clock = 0;
        self.eq_clock = 0;
        self.report_clock = 0;
        self.since_reset = 0;
        self.analyses = 0;
        self.decisions = 0;
        self.display.fill(0.);
        self.clear_filters();
        self.prepare();
        self.publish(false);
    }

    /// Clear recursive filter memory independently of the timeline. In Off
    /// we stop advancing the filters once the wet fade finishes. Resuming
    /// from this state must never replay energy from before the suspension.
    fn clear_filters(&mut self) {
        self.offset = 0.;
        self.match_db = 0.;
        self.out_gain = 1.;
        self.clear_memory();
        self.display[8..12].fill(0.);
        for b in self.bank.iter_mut() {
            b.filter = Biquad::default();
            b.target = Biquad::default();
            b.eq_state = Default::default();
            b.smoothed = 0.;
            b.tone = 0.;
            b.requested = 0.;
        }
    }
    pub fn clear_memory(&mut self) {
        self.measured.clear();
        self.period_frames = 0;
        self.activity = false;
        self.aux_active = false;
        for b in self.bank.iter_mut() {
            b.states = Default::default();
            b.power = 0.;
            b.integrated = 0.;
            b.history = 0.;
        }
        self.display[HEADER + 2 * N..HEADER + 4 * N].fill(-140.);
    }
    fn prepare(&mut self) {
        let p = self.params;
        self.mode = p.mode;
        self.quality = match p.mode {
            1 => 0,
            2 => 2,
            _ => p.quality,
        };
        self.depth = if p.mode == 1 { 1 } else { self.quality + 2 };
        self.latency =
            if p.enabled { (self.rate as usize * (if self.mode == 1 { 2 } else { 21 }) + 500) / 1000 } else { 0 };
        self.wet = if p.enabled && !p.bypass && !p.session { 1. } else { 0. };
        self.out_gain = 1.;
        self.offset = 0.;
        self.dry_gain = self.trim.gain;
        for (i, b) in self.bank.iter_mut().enumerate() {
            // Increasing the order rejects more energy outside a critical
            // band. Retune its width so quality never changes FIFO latency.
            b.analysis = design_band_pass(self.rate as f64, b.hz, b.q * [1.26, 0.98, 0.83, 0.73][self.depth - 1]);
            b.active = self.range[i];
        }
    }
    pub fn set(&mut self, values: &[f32; PATCH]) {
        let p = Settings::parse(values);
        if p.reset != self.params.reset {
            self.held = [0.; 4];
            self.live_peak = [0.; 4];
        }
        let strength = 36. * (p.boost / 36.).tanh();
        for (i, b) in self.bank.iter().enumerate() {
            self.range[i] = mask(p, b.hz);
            self.tonal[i] = strength * b.loudness_curve;
        }
        if self.started && p.enabled && !self.params.enabled && self.wet == 0. {
            self.clear_filters();
            for (b, &active) in self.bank.iter_mut().zip(self.range.iter()) {
                b.active = active;
            }
        }
        self.params = p;
        self.trim = Trim {
            gain: if p.enabled { gain(p.gain) } else { 1. },
            enabled: p.enabled,
            wet: p.enabled && !p.bypass && !p.session,
        };
        // A mode change is committed only at a clean stream boundary. Off can
        // finish a running queue dry, without dropping or duplicating frames.
        if !self.started {
            self.prepare();
        }
        self.publish(false);
    }

    fn listen(&mut self, input: &[f64], aux: &[f32]) {
        let external = self.params.side && !aux.is_empty();
        if self.aux_active != external {
            self.clear_memory();
            self.aux_active = external;
        }
        let count = if external { aux.len().min(2) } else { self.channels };
        for ch in 0..count {
            let v = valid(if external { aux[ch] as f64 } else { input[ch] });
            // Sum power AFTER analysis, never collapse stereo to (L+R)/2.
            for b in self.bank.iter_mut() {
                let mut y = v;
                let filter = b.analysis;
                for state in b.states[ch][..self.depth].iter_mut() {
                    y = filter.run(state, y);
                }
                b.power += y * y;
            }
        }
        self.period_frames += 1;
        self.model_clock += 1000;
        if self.model_clock >= self.rate {
            self.model_clock -= self.rate;
            self.model(count);
            self.analyses += 1;
            self.period_frames = 0;
        }
        self.eq_clock += 300;
        if self.eq_clock >= self.rate {
            self.eq_clock -= self.rate;
            self.adjust();
            self.decisions += 1;
        }
    }

    fn model(&mut self, count: usize) {
        let p = self.params;
        let mut level = [0.; N];
        let mut useful = [0.; N];
        let mut slope = [0.; N];
        let mut energy = 0.;
        let mut instantaneous = 0.;
        let elapsed = self.period_frames as f64 / self.rate as f64;
        let integrate = 1. - (-elapsed / if self.mode == 1 { 0.010 } else { 0.024 }).exp();
        let slow = 1. - (-elapsed / 2.5).exp();
        let gate = 1. - (-elapsed / 0.009).exp();
        for (i, b) in self.bank.iter_mut().enumerate() {
            let power = b.power / (self.period_frames * count as u32) as f64;
            b.power = 0.;
            instantaneous += power;
            b.integrated += integrate * (power - b.integrated);
            b.active += gate * (self.range[i] - b.active);
            energy += b.integrated;
            level[i] = db(b.integrated);
            useful[i] = level[i] + b.ear + db(b.active * b.active);
            slope[i] = upper_slope(b.hz as f32, (level[i] + 90.) as f32) as f64;
        }
        self.activity = energy > 1.0e-8;
        let mut recover_area = 0.;
        let mut active_area = 0.;
        let mut above = 0f64;
        let mut below = 0f64;

        let prominence = db(instantaneous) - db(energy);
        let protect = 1. - 0.68 * smooth((prominence - 3.) / 10.);
        let avg = db(energy);
        let erb_step = (1. + 0.00437 * self.bank[N - 1].hz).log10() * 21.4 / (N - 1) as f64;
        let master = self.mode == 2;
        for i in 0..N {
            let b = &mut self.bank[i];
            let mut masking = b.threshold;
            let mut neighbourhood = 0.;
            let mut neighbours = 0.;
            // Bark-dependent simultaneous masking with level-dependent high
            // side spreading. Excluded ranges cannot mask included ones.
            let mut neighbour_peak = -140f64;
            for j in i.saturating_sub(9)..(i + 10).min(N) {
                if i == j {
                    continue;
                }
                let distance = i.abs_diff(j) as f64;
                let fall = if j < i { slope[j] } else { 27. };
                masking = masking.max(useful[j] - 6. - fall * 0.62 * distance * erb_step);
                if distance <= 3. && useful[j] > -120. {
                    let scale = 1. / distance;
                    neighbourhood += useful[j] * scale;
                    neighbours += scale;
                    neighbour_peak = neighbour_peak.max(useful[j]);
                }
            }
            let perceived = level[i] + b.ear;
            let local = if neighbours > 0. { neighbourhood / neighbours } else { perceived };
            let relief = perceived - masking;
            let relative = level[i] - avg;
            if self.activity && b.history == 0. {
                b.history = relative;
            }
            let jump = (relative - b.history).clamp(-18., 18.);
            if self.activity {
                b.history += slow * jump;
            }
            let confidence = smooth((level[i] - b.threshold - 2.) / 15.) * smooth((level[i] + 79.) / 16.);
            let dominance = (perceived - local) * 0.43 + (perceived - neighbour_peak).min(14.) * 0.42 + 0.15 * jump;
            // Bias shifts the classification boundary, before amount. An
            // area meter therefore changes even for an uneven energy split.
            let r = smooth(0.5 + (p.bias * 15. - dominance) / 20.);
            let shape = b.active * confidence;
            let scarcity = ((neighbour_peak - perceived - 1.5) * 0.14).clamp(0., 2.);
            let obscured = ((11. - relief) * 0.32).clamp(0., 4.6);
            let detail = (obscured + scarcity).min(5.2) * smooth((relief + 36.) / 27.);
            let excess = ((dominance - if master { 0.4 } else { 1.0 }) * 0.42 + jump.max(0.) * 0.12).clamp(0., 5.8);
            let up = r * p.recover * detail;
            let down = (1. - r) * p.tame * excess;
            let brighten = p.brighten * b.tilt * (0.62 * (up + down) + 1.2 * (r * p.recover + (1. - r) * p.tame));
            let correction = if self.activity && p.adaptive() { (up - down + brighten) * shape * protect } else { 0. };
            b.requested = correction.clamp(-15., 15.);
            recover_area += r * shape;
            active_area += shape;
            above = above.max(correction);
            below = below.min(correction);
            self.display[HEADER + 2 * N + i] = level[i] as f32;
            self.display[HEADER + 3 * N + i] = (masking - b.ear) as f32;
        }
        self.display[8] = above as f32;
        self.display[9] = below as f32;
        self.display[10] =
            if p.adaptive() && active_area > 0. { (2. * recover_area / active_area - 1.) as f32 } else { 0. };
    }

    fn adjust(&mut self) {
        let mut before = 0.;
        let mut after = 0.;
        let mut targets = [0.; N];
        let mut fitted = [0.; N];
        let (attack, release) = match self.mode {
            1 => (0.010, 0.12),
            2 => (0.034, 0.24),
            _ => (0.021, 0.18),
        };
        let attack = 1. - (-1f64 / (300. * attack)).exp();
        let release = 1. - (-1f64 / (300. * release)).exp();
        for (i, b) in self.bank.iter_mut().enumerate() {
            let alpha = if b.requested.abs() > b.smoothed.abs() { attack } else { release };
            b.smoothed += alpha * (b.requested - b.smoothed);
            // A global equal-loudness contour must never pass through the
            // frequency mask (even indirectly, via the smoothing kernel).
            let alpha = if self.tonal[i].abs() > b.tone.abs() { attack } else { release };
            b.tone += alpha * (self.tonal[i] - b.tone);
        }
        for (i, b) in self.bank.iter().enumerate() {
            let left = self.bank[i.saturating_sub(1)].smoothed;
            let right = self.bank[(i + 1).min(N - 1)].smoothed;
            // Do not leak excluded content into the unmasking calculation.
            let adaptive = b.smoothed + 0.10 * b.active * (left + right - 2. * b.smoothed);
            targets[i] = (b.tone + adaptive).clamp(-15., 15.);
        }
        // Damped residual solves on the measured small-signal overlap matrix.
        // More iterations at high quality, bounded even for narrow bands.
        for _ in 0..(3 + 2 * self.quality + usize::from(self.mode == 2) * 2) {
            let previous = fitted;
            for i in 0..N {
                let predicted = self.overlap[i].iter().zip(previous.iter()).map(|(a, b)| a * b).sum::<f64>();
                fitted[i] = (previous[i] + 0.43 * (targets[i] - predicted)).clamp(-12., 12.);
            }
        }
        for (i, b) in self.bank.iter_mut().enumerate() {
            b.target = b.design(i, self.rate as f64, fitted[i]);
            // Ear-weighted energy with a mild compression of dominant bands.
            let weighted = b.integrated * gain(2. * b.ear);
            let e = weighted / (1. + 8. * weighted);
            let predicted = self.overlap[i].iter().zip(fitted.iter()).map(|(a, b)| a * b).sum::<f64>();
            before += e;
            after += e * gain(2. * predicted);
        }
        let target = if self.activity && before > 1e-14 && after > 1e-14 {
            (db(before) - db(after)).clamp(-10., 10.)
        } else {
            0.
        };
        let target = if self.params.boost != 0. || self.params.adaptive() {
            self.measured.corrected(target, self.rate)
        } else {
            0.
        };
        self.match_db += (target - self.match_db) * if self.since_reset < self.rate as u64 / 25 { 0.38 } else { 0.10 };
        self.out_gain = gain(self.match_db);
    }

    fn emit(&mut self, frame: &mut [f64], trim: Trim) {
        if !trim.enabled && self.wet == 0. && self.dry_gain == 1. {
            return;
        }
        let wanted = if trim.wet { 1. } else { 0. };
        self.wet += (wanted - self.wet) * self.time_alpha;
        if (wanted - self.wet).abs() < 1e-6 {
            self.wet = wanted;
        }
        self.dry_gain += (trim.gain - self.dry_gain) * self.time_alpha;
        if (trim.gain - self.dry_gain).abs() < 1e-9 {
            self.dry_gain = trim.gain;
        }
        self.offset += (self.out_gain - 1. - self.offset) * self.time_alpha;
        for b in self.bank.iter_mut() {
            b.filter.approach(&b.target, self.glide);
        }
        let mut sums = [0.; 2];
        for (c, x) in frame[..self.channels].iter_mut().enumerate() {
            let dry = *x;
            let mut wet = dry;
            for b in self.bank.iter_mut() {
                wet = b.filter.run(&mut b.eq_state[c], wet);
            }
            self.measured.accumulate(c, dry, wet, &mut sums);
            // Gain is explicitly post-match. A/B uses the same intentional
            // trim for both paths. Off fades to unmodified input instead.
            let y = (dry + self.wet * (wet * (1. + self.offset) - dry)) * self.dry_gain;
            *x = if y.is_finite() { y } else { dry };
            if c < 2 {
                self.live_peak[c] = self.live_peak[c].max(dry.abs());
                self.live_peak[c + 2] = self.live_peak[c + 2].max(x.abs());
                for k in [c, c + 2] {
                    if self.live_peak[k] > 0.25118864315 {
                        self.held[k] = self.held[k].max(self.live_peak[k]);
                    }
                }
            }
        }
        self.measured.update(sums);
    }

    /// Interleaved caller owns the small per-frame scratch. Returns false
    /// only while filling the FIFO; the caller must then emit zero frames.
    #[inline]
    pub fn push(&mut self, frame: &mut [f64], aux: &[f32]) -> bool {
        if self.latency == 0 {
            return true;
        }
        self.started = true;
        self.since_reset += 1;
        if self.params.enabled || self.wet > 0. {
            self.listen(frame, aux);
        }
        let ready = self.pending == self.latency;
        let trim = self.trims[self.head];
        self.trims[self.head] = self.trim;
        let index = self.head * self.channels;
        for c in 0..self.channels {
            let x = valid(frame[c]);
            frame[c] = self.delay[index + c];
            self.delay[index + c] = x;
        }
        self.head += 1;
        if self.head == self.latency {
            self.head = 0;
        }
        if !ready {
            self.pending += 1;
        }
        if ready {
            self.emit(frame, trim);
        }
        self.report_clock += self.params.hz;
        if self.report_clock >= self.rate {
            self.report_clock -= self.rate;
            self.publish(true);
        }
        ready
    }

    /// Pop a real delayed frame including the final one. Unlike feeding an
    /// extra block of zeros this never creates a new tail after end-of-stream.
    pub fn drain_frame(&mut self, frame: &mut [f64]) -> bool {
        if self.pending == 0 {
            return false;
        }
        let idx = (self.head + self.latency - self.pending) % self.latency * self.channels;
        frame[..self.channels].copy_from_slice(&self.delay[idx..idx + self.channels]);
        self.pending -= 1;
        self.emit(frame, self.trims[idx / self.channels]);
        if self.pending == 0 {
            self.publish(false);
        }
        true
    }

    fn publish(&mut self, decay_peaks: bool) {
        let d = &mut self.display;
        d[0] = self.rate as f32;
        d[1] = self.channels as f32;
        d[2] = self.latency as f32;
        d[3] = self.mode as f32;
        d[4] = self.quality as f32;
        d[5] = db((1. + self.wet * self.offset).powi(2)) as f32;
        d[6] = self.wet as f32;
        d[7] = self.activity as u8 as f32;
        for i in 0..4 {
            d[12 + i] = db(self.live_peak[i].powi(2)) as f32;
            d[16 + i] = db(self.held[i].powi(2)) as f32;
            if decay_peaks {
                self.live_peak[i] *= 0.1f64.powf(1.2 / self.params.hz as f64);
            }
        }
        d[20] = self.analyses as f32;
        d[21] = self.decisions as f32;
        d[22] = self.aux_active as u8 as f32;
        d[23] = self.params.enabled as u8 as f32;
        d[24] = (self.since_reset & 0x00FF_FFFF) as f32;
        d[25] = self.params.session as u8 as f32;
        d[26] = self.params.bypass as u8 as f32;
        d[27] = db(self.dry_gain.powi(2)) as f32;
        let mut used = 0.;
        let mut raised = 0.;
        let mut centre = 0.;
        let mut changed = 0.;
        for (i, b) in self.bank.iter().enumerate() {
            let power =
                if self.latency == 0 { 1. } else { applied_power(&self.bank, b.cos, self.wet, 1. + self.offset) };
            let response = db(power);
            d[HEADER + i] = b.hz as f32;
            d[HEADER + N + i] = response as f32;
            d[HEADER + 4 * N + i] = b.active as f32;
            let e = b.integrated * gain(b.ear * 2.);
            used += e;
            raised += e * power;
            centre += e * b.tilt;
            changed += e * b.tilt * power;
        }
        d[11] = if self.activity && used > 1e-14 && raised > 1e-14 {
            ((changed / raised - centre / used) * 100.).clamp(-100., 100.) as f32
        } else {
            0.
        };
        self.dirty = true;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn since_reset_counter_stays_exact_past_24_bits() {
        let mut e = Studio::new(48000, 2);
        let mut patch = OFF;
        patch[0] = 1.;
        e.set(&patch);
        e.since_reset = (1u64 << 30) + 123;
        e.publish(false);
        let before = e.snapshot()[24];
        assert_eq!(before, (e.since_reset & 0x00FF_FFFF) as f32);
        for _ in 0..1600 {
            let mut frame = [0.0, 0.0];
            e.push(&mut frame, &[]);
        }
        let after = e.snapshot()[24];
        assert_ne!(after, before);
        assert_eq!(after, (e.since_reset & 0x00FF_FFFF) as f32);
    }

    #[test]
    fn set_does_not_decay_live_peaks() {
        let mut e = Studio::new(48000, 2);
        let mut patch = OFF;
        patch[0] = 1.;
        e.set(&patch);
        e.live_peak = [0.5, 0.5, 0.5, 0.5];
        e.publish(false);
        let initial_db = e.snapshot()[12];
        for i in 0..30 {
            patch[1] = (i * 3) as f32;
            e.set(&patch);
        }
        assert_eq!(e.live_peak[0], 0.5);
        assert_eq!(e.snapshot()[12], initial_db);
        e.publish(true);
        assert!(e.live_peak[0] < 0.5);
    }
}
