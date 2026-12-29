// Two pictures of one artwork on top of each other, with a line to drag between then and now, as
// CompareView in Milestones.kt.

import { h, svg } from "./ui.js";

const STEP = 0.05;

// before and after are image URLs. Actions gets a function that closes the view and returns buttons.
export function showComparison(title, before, after, actions) {
  const past = h("img", { src: before, alt: "", draggable: false });
  const line = h("div", { className: "compare-line" }, h("span", {}));
  const stage = h("div", {
    className: "compare-stage", tabIndex: 0, role: "slider", ariaLabel: "Drag to compare then and now", ariaValueMin: "0", ariaValueMax: "100",
  }, h("img", { src: after, alt: "", draggable: false }), past,
  h("div", { className: "compare-tag" }, "Then"), h("div", { className: "compare-tag now" }, "Now"), line);
  let share = 0.5;
  const place = (value) => {
    share = Math.min(1, Math.max(0, value));
    stage.style.setProperty("--share", `${share * 100}%`);
    stage.classList.toggle("no-then", share < 0.12);
    stage.classList.toggle("no-now", share > 0.88);
    stage.setAttribute("aria-valuenow", String(Math.round(share * 100)));
  };
  const follow = (event) => {
    const box = stage.getBoundingClientRect();
    place((event.clientX - box.left) / box.width);
  };
  stage.addEventListener("pointerdown", (event) => {
    stage.setPointerCapture(event.pointerId);
    follow(event);
  });
  stage.addEventListener("pointermove", (event) => { if (stage.hasPointerCapture(event.pointerId)) follow(event); });
  const keys = (event) => {
    if (event.key === "Escape" && !document.querySelector(".sheet")) close();
    if (event.key === "ArrowLeft") place(share - STEP);
    if (event.key === "ArrowRight") place(share + STEP);
    // The drawing underneath keeps its shortcuts to itself meanwhile.
    if (!event.target.closest?.("input")) event.stopPropagation();
  };
  const close = () => {
    window.removeEventListener("keydown", keys, true);
    view.remove();
    URL.revokeObjectURL(before);
    URL.revokeObjectURL(after);
  };
  const view = h("div", { className: "compare-view" },
    h("div", { className: "row" },
      h("div", { className: "grow compare-title", translate: false }, title), actions(close),
      h("button", { className: "icon", ariaLabel: "Close", onClick: close }, svg("close"))),
    h("div", { className: "compare-space" }, stage));
  place(share);
  window.addEventListener("keydown", keys, true);
  document.body.append(view);
  stage.focus();
}
