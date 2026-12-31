/// Stateful, zero-allocation real-time audio DSP chain.
///
/// Holds preallocated scratch memory so steady-state audio callbacks do not allocate on the heap.
/// Avoid logging or panicking inside `process_interleaved`.
pub struct DspChain {
    sample_rate: u32,
    channels: usize,
    gain: f32,
    scratch: Vec<f32>,
}

pub const SCRATCH_CAPACITY: usize = 4096;

impl DspChain {
    pub fn new(sample_rate: u32, channels: u32) -> Self {
        let sr = sample_rate.clamp(8_000, 192_000);
        let ch = (channels as usize).clamp(1, 2);
        Self {
            sample_rate: sr,
            channels: ch,
            gain: 1.0,
            scratch: vec![0.0; SCRATCH_CAPACITY],
        }
    }

    #[inline]
    pub fn sample_rate(&self) -> u32 {
        self.sample_rate
    }

    #[inline]
    pub fn channels(&self) -> usize {
        self.channels
    }

    #[inline]
    pub fn set_gain(&mut self, gain: f32) {
        if gain.is_finite() {
            self.gain = gain.clamp(0.0, 8.0);
        }
    }

    #[inline]
    pub fn reset(&mut self) {
        self.scratch.fill(0.0);
    }

    #[inline]
    pub fn scratch_mut(&mut self, len: usize) -> Option<&mut [f32]> {
        if len <= self.scratch.len() {
            Some(&mut self.scratch[..len])
        } else {
            None
        }
    }

    /// Processes interleaved normalized f32 PCM samples (`-1.0..=1.0`) in place.
    /// Applies gain scaling and soft clipping via `tanh` when exceeding unity headroom.
    pub fn process_interleaved(&mut self, samples: &mut [f32], frame_count: usize) {
        let total = match frame_count.checked_mul(self.channels) {
            Some(n) => n.min(samples.len()),
            None => return,
        };
        let gain = self.gain;
        for sample in &mut samples[..total] {
            let x = if sample.is_finite() {
                *sample * gain
            } else {
                0.0
            };
            *sample = if x.abs() > 1.0 { x.tanh() } else { x };
        }
    }

    /// Processes the first `frame_count * channels` samples currently stored in the internal
    /// preallocated scratch buffer, avoiding any per-block allocation.
    pub fn process_scratch(&mut self, frame_count: usize) -> usize {
        let total = match frame_count.checked_mul(self.channels) {
            Some(n) => n.min(self.scratch.len()),
            None => return 0,
        };
        let gain = self.gain;
        for sample in &mut self.scratch[..total] {
            let x = if sample.is_finite() {
                *sample * gain
            } else {
                0.0
            };
            *sample = if x.abs() > 1.0 { x.tanh() } else { x };
        }
        total
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn processes_gain_and_soft_limits() {
        let mut chain = DspChain::new(48_000, 2);
        chain.set_gain(2.0);
        let mut buf = [0.25f32, -0.25f32, 1.0f32, -1.0f32];
        chain.process_interleaved(&mut buf, 2);
        assert!((buf[0] - 0.5).abs() < 1e-6);
        assert!((buf[1] + 0.5).abs() < 1e-6);
        assert!(buf[2] > 0.9 && buf[2] < 1.0);
        assert!(buf[3] < -0.9 && buf[3] > -1.0);
    }

    #[test]
    fn sanitizes_non_finite_samples() {
        let mut chain = DspChain::new(44_100, 2);
        let mut buf = [f32::NAN, f32::INFINITY, f32::NEG_INFINITY, 0.5];
        chain.process_interleaved(&mut buf, 2);
        assert_eq!(buf[0], 0.0);
        assert_eq!(buf[1], 0.0);
        assert_eq!(buf[2], 0.0);
        assert!((buf[3] - 0.5).abs() < 1e-6);
    }

    #[test]
    fn clamps_invalid_init_params() {
        let chain = DspChain::new(0, 99);
        assert_eq!(chain.sample_rate(), 8_000);
        assert_eq!(chain.channels(), 2);
    }
}
