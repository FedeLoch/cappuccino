// Fingers, pens, and keys.

import { toUi } from "../ui.js";
import { companion, engine, touches } from "../app.js";
import { fadeChrome, toggleInterface } from "./bars.js";
import { endPick } from "./color.js";
import { placeCompanion, scheduleNap } from "./companion.js";
import { endStroke } from "./guides.js";
import { redo, undo } from "./layers.js";
import { sketchUp } from "./sketch.js";
import { endToolGesture } from "./selection.js";
import { TAP_TIMEOUT_MS, TAP_TRAVEL, app, canvas } from "./state.js";
import { snapTimer } from "./strokes.js";
import {
  endViewGesture, liquifyPointer, liquifyPointerEvent, transformPointer, transforming,
} from "./transform.js";
import { queueCompose } from "./view.js";

export function capture(event) {
  try {
    canvas.setPointerCapture(event.pointerId);
  } catch {
    // Synthetic events from tests have no real pointer to capture.
  }
}

export function finishPointer(event, cancelled) {
  if (event.pointerId === app.guidePointer) {
    app.guidePointer = -1;
    app.guideTouch?.(event, "up");
    return;
  }
  if (transforming) {
    transformPointer(event, "up");
    return;
  }
  if (event.pointerId === liquifyPointer) {
    liquifyPointerEvent(event, "up");
    return;
  }
  if (event.pointerId === app.pickPointer) {
    app.pickPointer = -1;
    endPick();
    return;
  }
  const sketched = sketchUp(event, cancelled);
  if (event.pointerId === app.strokePointer) {
    app.strokePointer = -1;
    clearTimeout(snapTimer);
    if (sketched) {
      // sketchUp() kept it.
    } else if (app.toolGesture) {
      endToolGesture(cancelled);
    } else if (cancelled) {
      engine._cap_cancel_stroke();
      queueCompose();
    } else {
      endStroke();
    }
    fadeChrome(1);
    const [restX, restY] = placeCompanion();
    companion.glance(toUi(event.clientX) - restX - 28, toUi(event.clientY) - restY - 28);
    scheduleNap();
    return;
  }
  if (event.pointerId === app.panPointer) {
    app.panPointer = -1;
    canvas.style.cursor = app.spaceHeld ? "grab" : "";
    return;
  }
  const lastGesture = app.gesture;
  if (!touches.delete(event.pointerId)) return;
  if (touches.size === 1 && !cancelled && lastGesture) endViewGesture(event, lastGesture);
  app.gesture = null;
  clearTimeout(app.holdTimer);
  // Taps with two, three, and four fingers undo, redo, and hide the interface, as on Android.
  // The first finger to lift ends the tap, so quick taps in a row each count.
  if (app.tapSpent || app.tapFingers < 2) return;
  app.tapSpent = true;
  const isTap = !cancelled && app.tapTravel < TAP_TRAVEL && event.timeStamp - app.tapStart < TAP_TIMEOUT_MS;
  if (isTap && app.tapFingers === 2) undo();
  if (isTap && app.tapFingers === 3) redo();
  if (isTap && app.tapFingers === 4) toggleInterface();
}

export function fingersMiddle() {
  let x = 0, y = 0;
  for (const touch of touches.values()) {
    x += touch.x;
    y += touch.y;
  }
  return { x: x / touches.size, y: y / touches.size };
}
