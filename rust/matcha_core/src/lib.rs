mod analysis;
mod audio_dsp;
mod optical_flow;

use audio_dsp::DspChain;
use jni::objects::{JClass, JFloatArray, JIntArray, JShortArray, ReleaseMode};
use jni::sys::{jfloat, jint, jlong, JNI_VERSION_1_6};
use jni::{JNIEnv, JavaVM};
use std::ffi::c_void;

#[no_mangle]
pub extern "system" fn JNI_OnLoad(_vm: JavaVM, _reserved: *mut c_void) -> jint {
    android_logger::init_once(
        android_logger::Config::default()
            .with_tag("MatchaNative")
            .with_max_level(log::LevelFilter::Info),
    );
    log::info!("libmatcha_core loaded");
    JNI_VERSION_1_6
}

/// JNI: `MatchaNative.estimateMotionField(prev, next, width, height, blockSize, searchRadius)`
/// Returns interleaved `[dx0, dy0, dx1, dy1, ...]` or `null` on invalid inputs / JNI failure.
#[no_mangle]
pub extern "system" fn Java_com_dylnezx_matcha_animator_engine_native_MatchaNative_estimateMotionField(
    env: JNIEnv,
    _class: JClass,
    prev: JIntArray,
    next: JIntArray,
    width: jint,
    height: jint,
    block_size: jint,
    search_radius: jint,
) -> jni::sys::jintArray {
    if width <= 0 || height <= 0 || block_size <= 0 || search_radius < 0 {
        return std::ptr::null_mut();
    }

    let w = width as usize;
    let h = height as usize;
    let Some(pixel_count) = w.checked_mul(h) else {
        return std::ptr::null_mut();
    };
    let Ok(prev_len) = env.get_array_length(&prev) else {
        return std::ptr::null_mut();
    };
    let Ok(next_len) = env.get_array_length(&next) else {
        return std::ptr::null_mut();
    };
    if prev_len < 0 || next_len < 0 {
        return std::ptr::null_mut();
    }
    if (prev_len as usize) < pixel_count || (next_len as usize) < pixel_count {
        return std::ptr::null_mut();
    }

    let mut prev_buf = vec![0i32; pixel_count];
    let mut next_buf = vec![0i32; pixel_count];
    if env.get_int_array_region(&prev, 0, &mut prev_buf).is_err() {
        return std::ptr::null_mut();
    }
    if env.get_int_array_region(&next, 0, &mut next_buf).is_err() {
        return std::ptr::null_mut();
    }

    let Some(mv) = optical_flow::estimate_motion_field(
        &prev_buf,
        &next_buf,
        w,
        h,
        block_size as usize,
        search_radius,
    ) else {
        return std::ptr::null_mut();
    };

    let Ok(len) = i32::try_from(mv.len()) else {
        return std::ptr::null_mut();
    };
    let Ok(out) = env.new_int_array(len) else {
        return std::ptr::null_mut();
    };
    if !mv.is_empty() && env.set_int_array_region(&out, 0, &mv).is_err() {
        return std::ptr::null_mut();
    }
    out.into_raw()
}

/// JNI: `MatchaNative.dspCreate(sampleRate, channels)` -> opaque pointer handle (`0` on invalid).
#[no_mangle]
pub extern "system" fn Java_com_dylnezx_matcha_animator_engine_native_MatchaNative_dspCreate(
    _env: JNIEnv,
    _class: JClass,
    sample_rate: jint,
    channels: jint,
) -> jlong {
    if sample_rate <= 0 || channels <= 0 {
        return 0;
    }
    let chain = Box::new(DspChain::new(sample_rate as u32, channels as u32));
    Box::into_raw(chain) as jlong
}

/// JNI: `MatchaNative.dspProcessInPlace(handle, interleaved, frameCount)`
/// Uses preallocated scratch memory when `frameCount * channels <= SCRATCH_CAPACITY` to avoid
/// per-block heap allocation on real-time audio threads.
#[no_mangle]
pub extern "system" fn Java_com_dylnezx_matcha_animator_engine_native_MatchaNative_dspProcessInPlace(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    interleaved: JFloatArray,
    frame_count: jint,
) {
    if handle == 0 || frame_count <= 0 {
        return;
    }
    let chain = unsafe { &mut *(handle as *mut DspChain) };
    let frames = frame_count as usize;
    let Some(requested_len) = frames.checked_mul(chain.channels()) else {
        return;
    };
    let Ok(array_len) = env.get_array_length(&interleaved) else {
        return;
    };
    if array_len <= 0 {
        return;
    }
    let copy_len = requested_len.min(array_len as usize);

    // Fast path: zero-allocation copy through preallocated scratch buffer.
    if copy_len <= audio_dsp::SCRATCH_CAPACITY {
        if let Some(buf) = chain.scratch_mut(copy_len) {
            if env.get_float_array_region(&interleaved, 0, buf).is_err() {
                return;
            }
            chain.process_scratch(frames);
            if let Some(processed) = chain.scratch_mut(copy_len) {
                let _ = env.set_float_array_region(&interleaved, 0, processed);
            }
            return;
        }
    }

    // Fallback for oversized offline blocks: process via JNI array elements.
    if let Ok(mut elems) = unsafe { env.get_array_elements(&interleaved, ReleaseMode::CopyBack) } {
        if !elems.is_empty() {
            let slice = unsafe { std::slice::from_raw_parts_mut(elems.as_ptr(), elems.len()) };
            chain.process_interleaved(slice, frames);
        }
    }
}

/// JNI: `MatchaNative.dspSetGain(handle, gain)`
#[no_mangle]
pub extern "system" fn Java_com_dylnezx_matcha_animator_engine_native_MatchaNative_dspSetGain(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    gain: jfloat,
) {
    if handle == 0 {
        return;
    }
    let chain = unsafe { &mut *(handle as *mut DspChain) };
    chain.set_gain(gain);
}

/// JNI: `MatchaNative.dspReset(handle)`
#[no_mangle]
pub extern "system" fn Java_com_dylnezx_matcha_animator_engine_native_MatchaNative_dspReset(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle == 0 {
        return;
    }
    let chain = unsafe { &mut *(handle as *mut DspChain) };
    chain.reset();
}

/// JNI: `MatchaNative.dspDestroy(handle)`
#[no_mangle]
pub extern "system" fn Java_com_dylnezx_matcha_animator_engine_native_MatchaNative_dspDestroy(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle != 0 {
        unsafe {
            drop(Box::from_raw(handle as *mut DspChain));
        }
    }
}

/// JNI: `MatchaNative.computeFftMagnitudes(samples)` -> single-sided magnitude array or `null`.
#[no_mangle]
pub extern "system" fn Java_com_dylnezx_matcha_animator_engine_native_MatchaNative_computeFftMagnitudes(
    env: JNIEnv,
    _class: JClass,
    samples: JFloatArray,
) -> jni::sys::jfloatArray {
    let Ok(len) = env.get_array_length(&samples) else {
        return std::ptr::null_mut();
    };
    if len < 2 || len > 65_536 {
        return std::ptr::null_mut();
    }
    let mut input = vec![0.0f32; len as usize];
    if env.get_float_array_region(&samples, 0, &mut input).is_err() {
        return std::ptr::null_mut();
    }
    let Some(mags) = analysis::hann_fft_magnitudes(&input) else {
        return std::ptr::null_mut();
    };
    let Ok(out_len) = i32::try_from(mags.len()) else {
        return std::ptr::null_mut();
    };
    let Ok(out) = env.new_float_array(out_len) else {
        return std::ptr::null_mut();
    };
    if env.set_float_array_region(&out, 0, &mags).is_err() {
        return std::ptr::null_mut();
    }
    out.into_raw()
}

/// JNI: `MatchaNative.detectBpm(pcm, sampleRate, channels)` -> BPM or `0f` if short/silent.
#[no_mangle]
pub extern "system" fn Java_com_dylnezx_matcha_animator_engine_native_MatchaNative_detectBpm(
    mut env: JNIEnv,
    _class: JClass,
    pcm: JShortArray,
    sample_rate: jint,
    channels: jint,
) -> jfloat {
    if sample_rate <= 0 || channels <= 0 {
        return 0.0;
    }
    let Ok(elems) = (unsafe { env.get_array_elements(&pcm, ReleaseMode::NoCopyBack) }) else {
        return 0.0;
    };
    if elems.is_empty() {
        return 0.0;
    }
    let slice = unsafe { std::slice::from_raw_parts(elems.as_ptr(), elems.len()) };
    analysis::detect_bpm_from_pcm(slice, sample_rate as u32, channels as u32)
}
