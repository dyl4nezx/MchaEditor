use rustfft::{num_complex::Complex, FftPlanner};
use std::f32::consts::PI;

/// Computes single-sided Hann-windowed FFT magnitudes (`len = n / 2 + 1`) using `rustfft`.
/// Normalized by Hann coherent gain (`4.0 / n`) so a full-scale sine yields ~1.0 (0 dBFS),
/// matching `AudioAnalyzer.kt`.
pub fn hann_fft_magnitudes(samples: &[f32]) -> Option<Vec<f32>> {
    let n = samples.len();
    if n < 2 || !n.is_power_of_two() || n > 65_536 {
        return None;
    }

    let denom = (n - 1) as f32;
    let mut buffer: Vec<Complex<f32>> = samples
        .iter()
        .enumerate()
        .map(|(i, &s)| {
            let w = 0.5 - 0.5 * (2.0 * PI * i as f32 / denom).cos();
            let v = if s.is_finite() { s * w } else { 0.0 };
            Complex { re: v, im: 0.0 }
        })
        .collect();

    let mut planner = FftPlanner::<f32>::new();
    let fft = planner.plan_fft_forward(n);
    fft.process(&mut buffer);

    let half_n = n / 2;
    let ref_scale = 4.0 / n as f32;
    let mut mags = Vec::with_capacity(half_n + 1);
    for c in buffer.iter().take(half_n + 1) {
        mags.push(c.re.hypot(c.im) * ref_scale);
    }
    Some(mags)
}

/// Detects musical tempo in BPM from interleaved 16-bit PCM audio using a dual-band
/// log-energy onset envelope and unbiased autocorrelation, matching `AudioBpmDetector.kt`.
/// Returns `0.0` if the buffer is too short (< 1.2s) or silent.
pub fn detect_bpm_from_pcm(pcm: &[i16], sample_rate: u32, channel_count: u32) -> f32 {
    const MIN_ANALYSIS_DURATION_MS: u64 = 1_200;
    const MAX_ANALYSIS_DURATION_MS: u64 = 30_000;
    const MIN_BPM: f64 = 60.0;
    const MAX_BPM: f64 = 185.0;

    if pcm.is_empty() || sample_rate == 0 {
        return 0.0;
    }

    let ch = (channel_count as usize).clamp(1, 2);
    let total_frames = pcm.len() / ch;
    let max_frames = ((sample_rate as u64 * MAX_ANALYSIS_DURATION_MS) / 1_000) as usize;
    let analyze_frames = total_frames.min(max_frames);
    let duration_ms = (analyze_frames as u64 * 1_000) / sample_rate as u64;
    if duration_ms < MIN_ANALYSIS_DURATION_MS || analyze_frames < sample_rate as usize {
        return 0.0;
    }

    // Reject silence via strided RMS.
    let mut sum_sq = 0.0f64;
    let rms_stride = (analyze_frames / 8_000).max(1);
    let mut rms_count = 0usize;
    let mut f_idx = 0usize;
    while f_idx < analyze_frames {
        let s = if ch == 1 {
            pcm[f_idx] as f64 / 32768.0
        } else {
            (pcm[f_idx * 2] as f64 + pcm[f_idx * 2 + 1] as f64) * 0.5 / 32768.0
        };
        sum_sq += s * s;
        rms_count += 1;
        f_idx += rms_stride;
    }
    let rms = if rms_count > 0 {
        (sum_sq / rms_count as f64).sqrt()
    } else {
        0.0
    };
    if rms < 1e-4 {
        return 0.0;
    }

    let hop_frames = (sample_rate / 200).max(32) as usize;
    let env_rate = sample_rate as f64 / hop_frames as f64;
    let env_frames = analyze_frames / hop_frames;
    if env_frames < 160 {
        return 0.0;
    }

    let lp_coeff = (-2.0 * std::f64::consts::PI * 250.0 / sample_rate as f64).exp() as f32;
    let mut lp_state = 0.0f32;
    let mut prev_low_log = 0.0f32;
    let mut prev_high_log = 0.0f32;

    let mut raw_flux = vec![0.0f32; env_frames];
    for h in 0..env_frames {
        let base_frame = h * hop_frames;
        let mut low_energy_sum = 0.0f64;
        let mut high_energy_sum = 0.0f64;
        for k in 0..hop_frames {
            let frame = base_frame + k;
            let mono = if ch == 1 {
                pcm[frame] as f32 / 32768.0
            } else {
                (pcm[frame * 2] as f32 + pcm[frame * 2 + 1] as f32) * 0.5 / 32768.0
            };
            lp_state = lp_coeff * lp_state + (1.0 - lp_coeff) * mono;
            let hp = mono - lp_state;
            low_energy_sum += (lp_state * lp_state) as f64;
            high_energy_sum += (hp * hp) as f64;
        }
        let low_mean = (low_energy_sum / hop_frames as f64) as f32;
        let high_mean = (high_energy_sum / hop_frames as f64) as f32;
        let low_log = (1.0 + 40.0 * low_mean).ln();
        let high_log = (1.0 + 40.0 * high_mean).ln();
        let d_low = (low_log - prev_low_log).max(0.0);
        let d_high = (high_log - prev_high_log).max(0.0);
        prev_low_log = low_log;
        prev_high_log = high_log;
        raw_flux[h] = if h == 0 { 0.0 } else { d_low * 1.25 + d_high };
    }

    let mean_half_win = ((0.175 * env_rate).round() as usize).clamp(4, 50);
    let mut prefix = vec![0.0f32; env_frames + 1];
    for i in 0..env_frames {
        prefix[i + 1] = prefix[i] + raw_flux[i];
    }

    let mut onset = vec![0.0f32; env_frames];
    let mut onset_energy = 0.0f64;
    for i in 0..env_frames {
        let lo = i.saturating_sub(mean_half_win);
        let hi = (i + mean_half_win).min(env_frames - 1);
        let local_mean = (prefix[hi + 1] - prefix[lo]) / (hi - lo + 1) as f32;
        let v = (raw_flux[i] - local_mean * 0.9).max(0.0);
        onset[i] = v;
        onset_energy += (v * v) as f64;
    }
    if onset_energy <= 1e-8 {
        return 0.0;
    }

    let min_lag = (((env_rate * 60.0) / MAX_BPM) as usize).max(4).saturating_sub(2);
    let max_candidate_lag = ((env_rate * 60.0) / MIN_BPM) as usize + 2;
    let max_acf_lag = (env_frames.saturating_sub(4)).min(max_candidate_lag * 2 + 2);
    if max_acf_lag <= min_lag + 4 {
        return 0.0;
    }

    let mut acf = vec![0.0f64; max_acf_lag + 1];
    let zero_lag: f64 = onset.iter().map(|&v| (v * v) as f64).sum();
    let norm_zero = (zero_lag / env_frames as f64).max(1e-9);
    acf[0] = 1.0;

    for lag in min_lag.max(1)..=max_acf_lag {
        let overlap = env_frames - lag;
        if overlap == 0 {
            break;
        }
        let mut sum = 0.0f64;
        for i in 0..overlap {
            sum += (onset[i] * onset[i + lag]) as f64;
        }
        acf[lag] = (sum / overlap as f64) / norm_zero;
    }

    let acf_at = |lag_exact: f64| -> f64 {
        if lag_exact < 1.0 || lag_exact >= (max_acf_lag - 1) as f64 {
            return 0.0;
        }
        let i0 = lag_exact as usize;
        let frac = lag_exact - i0 as f64;
        acf[i0] * (1.0 - frac) + acf[i0 + 1] * frac
    };

    let score_bpm = |bpm: f64| -> f64 {
        let lag = (env_rate * 60.0) / bpm;
        let s1 = acf_at(lag);
        let s2 = if lag * 2.0 < (max_acf_lag - 1) as f64 {
            acf_at(lag * 2.0)
        } else {
            s1 * 0.5
        };
        let z = (bpm - 118.0) / 45.0;
        let prior = 0.72 + 0.28 * (-0.5 * z * z).exp();
        (s1 + 0.45 * s2) * prior
    };

    let mut best_bpm = 120.0f64;
    let mut best_score = f64::NEG_INFINITY;
    let mut bpm = MIN_BPM;
    while bpm <= MAX_BPM + 1e-6 {
        let sc = score_bpm(bpm);
        if sc > best_score {
            best_score = sc;
            best_bpm = bpm;
        }
        bpm += 0.5;
    }
    if best_score <= 0.02 {
        return 0.0;
    }

    let mut refined_bpm = best_bpm;
    let mut refined_score = best_score;
    let mut cand = (best_bpm - 1.5).max(MIN_BPM);
    let end_cand = (best_bpm + 1.5).min(MAX_BPM);
    while cand <= end_cand + 1e-6 {
        let sc = score_bpm(cand);
        if sc > refined_score {
            refined_score = sc;
            refined_bpm = cand;
        }
        cand += 0.1;
    }

    let nearest_int = refined_bpm.round();
    let final_bpm = if (refined_bpm - nearest_int).abs() <= 0.30 {
        nearest_int as f32
    } else {
        ((refined_bpm * 10.0).round() / 10.0) as f32
    };
    final_bpm.clamp(20.0, 350.0)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fft_peaks_at_sine_bin() {
        let n = 1024usize;
        let bin = 32.0f32;
        let signal: Vec<f32> = (0..n)
            .map(|i| (2.0 * PI * bin * i as f32 / n as f32).sin())
            .collect();
        let mags = hann_fft_magnitudes(&signal).expect("valid FFT size");
        assert_eq!(mags.len(), n / 2 + 1);
        let (peak_bin, peak_val) = mags
            .iter()
            .copied()
            .enumerate()
            .max_by(|a, b| a.1.total_cmp(&b.1))
            .unwrap();
        assert_eq!(peak_bin, 32);
        assert!(peak_val > 0.9 && peak_val < 1.1);
    }

    #[test]
    fn fft_rejects_non_power_of_two() {
        assert!(hann_fft_magnitudes(&vec![0.0; 100]).is_none());
        assert!(hann_fft_magnitudes(&[]).is_none());
    }

    #[test]
    fn bpm_returns_zero_on_silence() {
        let silence = vec![0i16; 44_100 * 3];
        assert_eq!(detect_bpm_from_pcm(&silence, 44_100, 1), 0.0);
    }

    #[test]
    fn bpm_detects_synthetic_120_bpm_clicks() {
        let sr = 22_050u32;
        let total = sr as usize * 6;
        let beat_samples = sr as usize / 2; // 120 BPM
        let mut pcm = vec![0i16; total];
        for start in (0..total).step_by(beat_samples) {
            for k in 0..400.min(total - start) {
                let env = (-(k as f32) / 100.0).exp();
                let s = (2.0 * PI * 120.0 * k as f32 / sr as f32).sin() * env * 28_000.0;
                pcm[start + k] = s as i16;
            }
        }
        let detected = detect_bpm_from_pcm(&pcm, sr, 1);
        assert!((detected - 120.0).abs() <= 2.0, "expected ~120 BPM, got {detected}");
    }
}
