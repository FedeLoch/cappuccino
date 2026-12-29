// The values you mark on a brush's size and opacity bars, as BrushSliders.kt keeps them on Android.

export const SLIDER_MAX = 1000;
export const MAX_MARKS = 4;
// How close a value has to be to count as being on a mark.
export const ON_MARK = 8;

// The mark within reach of a slider's value, or null.
export function markNear(marks, value, reach) {
  let best = null;
  for (const mark of marks) if (best === null || Math.abs(mark - value) < Math.abs(best - value)) best = mark;
  return best !== null && Math.abs(best - value) <= reach ? best : null;
}

// The marks once the one at a value is taken off, or a new one is put there.
export function toggleMark(marks, value) {
  const near = markNear(marks, value, ON_MARK);
  if (near !== null) return marks.filter((mark) => mark !== near);
  return marks.length < MAX_MARKS ? [...marks, value].sort((a, b) => a - b) : marks;
}
