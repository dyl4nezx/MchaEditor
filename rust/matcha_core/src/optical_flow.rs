use rayon::prelude::*;

#[inline(always)]
fn luma(pixel: i32) -> i32 {
    let p = pixel as u32;
    let r = ((p >> 16) & 0xFF) as i32;
    let g = ((p >> 8) & 0xFF) as i32;
    let b = (p & 0xFF) as i32;
    (r * 299 + g * 587 + b * 114) / 1000
}

/// Classical block-matching motion estimation (SAD) matching `OpticalFlowInterpolator.kt`.
///
/// Input pixels are packed `ARGB_8888` integers (`0xAARRGGBB`) from `Bitmap.getPixels`.
/// Returns a flat `Vec<i32>` of length `rows * cols * 2` holding interleaved `[dx0, dy0, dx1, dy1, ...]`,
/// where `cols = width / block_size` and `rows = height / block_size`.
pub fn estimate_motion_field(
    prev: &[i32],
    next: &[i32],
    width: usize,
    height: usize,
    block_size: usize,
    search_radius: i32,
) -> Option<Vec<i32>> {
    if width == 0 || height == 0 || block_size == 0 || search_radius < 0 {
        return None;
    }
    let pixel_count = width.checked_mul(height)?;
    if prev.len() < pixel_count || next.len() < pixel_count {
        return None;
    }

    let cols = width / block_size;
    let rows = height / block_size;
    if cols == 0 || rows == 0 {
        return Some(Vec::new());
    }

    let out_len = rows.checked_mul(cols)?.checked_mul(2)?;
    let mut out = vec![0i32; out_len];
    let w_i32 = i32::try_from(width).ok()?;
    let h_i32 = i32::try_from(height).ok()?;
    let stride_row = cols * 2;

    out.par_chunks_mut(stride_row)
        .enumerate()
        .for_each(|(by, row_slice)| {
            let base_y = by * block_size;
            for bx in 0..cols {
                let base_x = bx * block_size;
                let mut best_dx = 0i32;
                let mut best_dy = 0i32;
                let mut best_sad = i32::MAX;

                let mut dy = -search_radius;
                while dy <= search_radius {
                    let mut dx = -search_radius;
                    while dx <= search_radius {
                        let mut sad = 0i32;
                        let mut valid = true;

                        let mut y = 0usize;
                        while y < block_size {
                            let py = base_y + y;
                            let ny = py as i32 + dy;
                            if ny < 0 || ny >= h_i32 {
                                valid = false;
                                break;
                            }
                            let prev_row_offset = py * width;
                            let next_row_offset = (ny as usize) * width;

                            let mut x = 0usize;
                            while x < block_size {
                                let px = base_x + x;
                                let nx = px as i32 + dx;
                                if nx < 0 || nx >= w_i32 {
                                    valid = false;
                                    break;
                                }
                                let a = luma(prev[prev_row_offset + px]);
                                let b = luma(next[next_row_offset + (nx as usize)]);
                                sad = sad.saturating_add((a - b).abs());
                                x += 4;
                            }
                            if !valid {
                                break;
                            }
                            y += 4;
                        }

                        if valid && sad < best_sad {
                            best_sad = sad;
                            best_dx = dx;
                            best_dy = dy;
                        }
                        dx += 2;
                    }
                    dy += 2;
                }

                let idx = bx * 2;
                row_slice[idx] = best_dx;
                row_slice[idx + 1] = best_dy;
            }
        });

    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn make_gray_block(width: usize, height: usize, cx: usize, cy: usize, half: usize) -> Vec<i32> {
        let mut buf = vec![0xFF000000u32 as i32; width * height];
        for y in cy.saturating_sub(half)..(cy + half).min(height) {
            for x in cx.saturating_sub(half)..(cx + half).min(width) {
                buf[y * width + x] = 0xFFFFFFFFu32 as i32;
            }
        }
        buf
    }

    #[test]
    fn detects_known_translation() {
        let w = 64;
        let h = 64;
        let prev = make_gray_block(w, h, 32, 32, 6);
        let next = make_gray_block(w, h, 36, 34, 6); // shifted +4x, +2y
        let mv = estimate_motion_field(&prev, &next, w, h, 16, 8).expect("valid dimensions");
        assert_eq!(mv.len(), 4 * 4 * 2);
        // Center block covering the bright square should track (+4, +2)
        let center_idx = (1 * 4 + 1) * 2;
        assert_eq!((mv[center_idx], mv[center_idx + 1]), (4, 2));
    }

    #[test]
    fn rejects_invalid_buffers() {
        assert!(estimate_motion_field(&[], &[], 16, 16, 16, 8).is_none());
        assert!(estimate_motion_field(&[0; 16], &[0; 16], 4, 4, 0, 8).is_none());
        assert!(estimate_motion_field(&[0; 16], &[0; 16], 4, 4, 16, -1).is_none());
    }

    #[test]
    fn handles_smaller_than_block_frame() {
        let img = vec![0i32; 8 * 8];
        let mv = estimate_motion_field(&img, &img, 8, 8, 16, 8).expect("should return empty vec");
        assert!(mv.is_empty());
    }
}
