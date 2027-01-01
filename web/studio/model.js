// 3D models to draw from.

import { tr } from "../i18n.js";
import { h, svg, uiScale } from "../ui.js";
import { HAND_POSES, MANNEQUIN_POSES, faceTurn, liftBody } from "../figure.js";
import { engine, modelPicker, pointsOffset } from "../app.js";
import { markUnsaved } from "./artworks.js";
import { canvasToScreen, drawOverlay } from "./companion.js";
import { bodyPlaced, facePlaced } from "./guides.js";
import {
  activeLayer, addLayer, deleteLayer, editLayers, layerById, refreshLayers, setEditingMask,
} from "./layers.js";
import {
  closePanel, gap, rerender, say, segmented, showPanel, mainChip, smallChip, toolSlider,
} from "./panels.js";
import { drawOnReference } from "./sketch.js";
import { app, loadPreference, savePreference } from "./state.js";
import { endPoses } from "./study.js";
import { dpr, queueCompose, toCanvasX, toCanvasY, viewLinear, zoom } from "./view.js";

const MODEL_PREVIEW_SIZE = 1024;
const MODEL_DRAG_PREVIEW_SIZE = 480;
let modelDragging = false;
let modelLayer = 0;
let modelLive = false;
let modelTouching = false;
let modelSettle = 0;
const MODEL_SETTLE_MS = 300;
let modelRendered = [0, 0];
// Each shape's number in model3d.h, its icon, and its name.
const MODEL_SHAPES = [
  [0, "figure", "Figure"], [1, "head", "Head"], [6, "hand", "Hand"], [2, "cube", "Box"],
  [3, "sphere", "Sphere"], [4, "cylinder", "Cylinder"], [7, "cone", "Cone"], [5, "model_file", "Your model"],
];
// How tall a shape starts out, as a share of the canvas.
const modelShare = (shape) => (shape === 0 ? 0.85 : shape === 1 || shape === 6 ? 0.55 : 0.45);
let modelBody = 0;  // Whose body the figure, head, and hand are, 0 a woman's or 1 a man's.
let modelHand = 0;
let modelShape = 0;
let lastShape = 0;  // What the 3D model showed before a scene.
let modelPose = 0;
let modelMoving = false;
let modelPosing = false;  // Dots on the figure's joints, to pose it by hand.
let modelCustom = null;   // A pose of your own, as the engine keeps it, while modelPose is -1.
let modelJoint = -1;      // The joint under your finger.
// The joints with a dot, by their place in the pose: head, neck, shoulders, elbows, hands, knees, feet.
const POSE_DOTS = [0, 2, 3, 6, 4, 7, 5, 8, 11, 14, 12, 15];
const POSE_VALUES = 51;
const DOT_RADIUS = 6;
const DOT_REACH = 26;
// Yaw, pitch, lens, center x, center y, size, light direction, light height, style.
const modelView = [0, 0, 0, 0, 0, 0, 0, 0, 0];
const modelCanvas = document.createElement("canvas");
let modelScale = 1;
export let modelShown = false;
let modelQueued = false;

// A reference is a model of its own: what it shows, a seed for each thing the dice decides, and how
// far it strays from real measures. As ScenePlan in scene.h.
const SCENE = 8;
const BUILT = ["Shape", "Roof", "Windows", "Details"];
const PEOPLE = ["Body", "Pose", "Face", "Hands"];
const THING = ["Shape", "Parts", "Details"];
// Icon, name, what each of its dice decides, its types, and the view to start from: turn, tip,
// perspective, and size as a share of the canvas. In the engine's order, as SceneKind in scene.h.
const SCENE_KINDS = [
  ["house", "House", BUILT, [], [0.55, 0.16, 0.45, 0.62]],
  ["building", "Building", BUILT, [], [0.55, 0.12, 0.6, 0.66]],
  ["street", "Street", BUILT, [], [0.08, 0.07, 0.95, 0.95]],
  ["town", "City", BUILT, [], [0.55, 0.42, 0.5, 0.66]],
  ["landscape", "Scenery", ["Land", "Rocks", "Trees", "Details"], [], [0.5, 0.32, 0.5, 0.7]],
  ["figure", "Person", PEOPLE, [], [0.3, 0.08, 0.35, 0.68]],
  ["people", "Lineup", PEOPLE, [], [0.12, 0.06, 0.3, 0.66]],
  ["head", "Face", ["Head", "Features", "Expression", "Tilt"], [], [0.35, 0.05, 0.35, 0.6]],
  ["rocks", "Rocks", ["Shape", "Cracks", "Pile", "Details"], ["Boulder", "Slabs", "Basalt", "Cairn", "Arch", "Crystals", "River stones"], [0.5, 0.2, 0.45, 0.58]],
  ["tree", "Tree", ["Trunk", "Branches", "Leaves", "Ground"], ["Oak", "Pine", "Palm", "Willow", "Birch", "Bare", "Windswept", "Baobab"], [0.4, 0.1, 0.45, 0.68]],
  ["plant", "Plant", ["Shape", "Leaves", "Pot", "Details"], ["Cactus", "Flowers", "Mushrooms", "Fern", "Succulent", "Big leaves", "Bamboo"], [0.4, 0.2, 0.4, 0.58]],
  ["lake", "Lake", ["Shore", "Land", "Trees", "Details"], ["Mountain lake", "Pond", "Island", "Waterfall", "River", "Cove"], [0.5, 0.45, 0.5, 0.7]],
  ["clothes", "Clothes", ["Body", "Pose", "Clothes", "Folds"], ["Casual", "Coat", "Dress", "Skirt", "Robe", "Cape", "Sportswear"], [0.3, 0.08, 0.35, 0.68]],
  ["still_life", "Still life", [...THING, "Arrangement"], ["Fruit", "Bottles", "Vases", "Tea", "Books", "Skull"], [0.45, 0.28, 0.5, 0.6]],
  ["furniture", "Furniture", THING, ["Chair", "Armchair", "Table", "Bookshelf", "Bed", "Lamp", "Stool"], [0.6, 0.22, 0.45, 0.58]],
  ["props", "Props", THING, ["Sword", "Shield", "Axe", "Chest", "Barrel", "Lantern", "Potion", "Crown"], [0.5, 0.2, 0.45, 0.56]],
];
const FACE = 7;
const CLOTHES = 12;
const SCENE_GROUPS = [["Places", [0, 1, 2, 3]], ["Nature", [4, 11, 9, 10, 8]], ["People", [5, 6, 7, CLOTHES]], ["Things", [13, 14, 15]]];
const groupOf = (kind) => SCENE_GROUPS.findIndex(([, kinds]) => kinds.includes(kind));
const lastInGroup = SCENE_GROUPS.map(([, kinds]) => kinds[0]);
const MOST_ROLLS_KEPT = 40;
const scene = {
  kind: 0, type: 0, seeds: [11, 4, 7, 5], fantasy: 0, motion: 0, height: 0.35, ...loadPreference("reference", {}),
};
const sceneKeeps = [false, false, false, false];
const sceneRolls = [];  // Seeds you rolled away from, to go back to.
const layerOf = { scene: 0, model: 0 };
let modelDoc = null;

export function applyScene() {
  engine._cap_model_scene(scene.kind, ...scene.seeds, scene.fantasy, scene.motion, scene.height, scene.type);
  savePreference("reference", scene);
}

function resetSceneView() {
  const [yaw, pitch, lens, share] = SCENE_KINDS[scene.kind][4];
  const size = Math.min(app.canvasWidth, app.canvasHeight * 1.2) * share;
  modelView.splice(0, 9, yaw, pitch, lens, app.canvasWidth * 0.34, app.canvasHeight / 2, size, 0.95, 0.55, modelView[8]);
}

function rollScene() {
  sceneRolls.push([...scene.seeds]);
  if (sceneRolls.length > MOST_ROLLS_KEPT) sceneRolls.shift();
  scene.seeds = scene.seeds.map((seed, index) => (sceneKeeps[index] ? seed : 1 + Math.floor(Math.random() * 1e6)));
  applyScene();
  changeModel(true);
  rerender();
}

export function openReference() {
  applyScene();
  openModel(SCENE);
}

// Something to draw that you didn't choose, sometimes real and sometimes not.
export function surpriseReference() {
  const any = (count) => Math.floor(Math.random() * count);
  scene.kind = any(SCENE_KINDS.length);
  scene.type = 0;
  scene.seeds = scene.seeds.map(() => 1 + any(1e6));
  scene.fantasy = any(2) * Math.random() * 0.7;
  scene.motion = Math.random() * 0.8;
  lastInGroup[groupOf(scene.kind)] = scene.kind;
  sceneKeeps.fill(false);
  resetSceneView();
  openReference();
}

// Leaves the reference hidden and opens a 3D layer with it as the surface, seen from the same side.
function drawOnScene() {
  const layer = layerById(modelLayer);
  const [yaw, pitch] = modelView;
  closePanel();
  if (drawOnReference(yaw, pitch) && layer) editLayers(() => { layerById(layer.id).visible = false; }, { structural: false });
}

function pickSceneKind(kind) {
  const before = SCENE_KINDS[scene.kind], now = SCENE_KINDS[kind];
  const layer = layerById(modelLayer);
  if (layer?.name === tr(before[1])) layer.name = tr(now[1]);
  // What's kept is about other things in another kind.
  if (now[2] !== before[2]) sceneKeeps.fill(false);
  if (kind !== scene.kind) scene.type = 0;
  lastInGroup[groupOf(scene.kind)] = scene.kind;
  scene.kind = lastInGroup[groupOf(kind)] = kind;
  applyScene();
  resetSceneView();
  changeModel(true);
  rerender();
}

// Which one of its kind to roll. The dice decides with the first.
function pickSceneType(type) {
  scene.type = type;
  applyScene();
  changeModel(true);
  rerender();
}

function scenePanel() {
  const [, , parts, types] = SCENE_KINDS[scene.kind];
  const group = groupOf(scene.kind);
  const change = (name, field) => toolSlider(name, Math.round(scene[field] * 100), (value) => {
    scene[field] = value / 100;
    applyScene();
    changeModel();
  });
  return h("div", { className: "column" },
    h("div", { className: "title" }, "Build a reference"),
    gap(segmented(SCENE_GROUPS.map(([name]) => name), group, (index) => pickSceneKind(lastInGroup[index]))),
    gap(h("div", { className: "tile-grid scene-kinds" }, SCENE_GROUPS[group][1].map((kind) => h("button", {
      className: kind === scene.kind ? "icon-tile on" : "icon-tile", ariaLabel: SCENE_KINDS[kind][1], onClick: () => pickSceneKind(kind),
    }, svg(SCENE_KINDS[kind][0]), h("span", {}, SCENE_KINDS[kind][1]))))),
    types.length > 0 && gap(h("div", { className: "chips wrap scene-types" },
      ["Any", ...types].map((name, type) => smallChip(name, type === scene.type, () => pickSceneType(type))))),
    gap(h("div", { className: "scene-roll" },
      h("button", { className: "chip main", onClick: rollScene }, svg("dice"), h("span", {}, "Roll another")),
      h("button", {
        className: "icon", ariaLabel: tr("Previous roll"), title: tr("Previous roll"), disabled: !sceneRolls.length,
        onClick: () => {
          scene.seeds = sceneRolls.pop();
          applyScene();
          changeModel(true);
          rerender();
        },
      }, svg("undo")))),
    gap(h("div", { className: "small" }, "Keep what you like. The dice changes the rest.")),
    gap(h("div", { className: "chips" }, parts.map((name, index) => smallChip(name, sceneKeeps[index], () => {
      sceneKeeps[index] = !sceneKeeps[index];
      rerender();
    })))),
    change("Proportions: from real to fantastic", "fantasy"),
    h("div", { className: "slider-pair" }, change(scene.kind === FACE ? "Calm to expressive" : "Still to dynamic", "motion"),
      change(scene.kind === FACE ? "Round to long" : group === 2 ? "Slim to sturdy" : "Height", "height")),
    ...placing());
}

function resetModelView() {
  if (modelShape === SCENE) {
    resetSceneView();
    return;
  }
  modelView.splice(0, 9, 0.4, 0.12, 0.35, app.canvasWidth / 2, app.canvasHeight / 2, app.canvasHeight * modelShare(modelShape), 2.36, 0.6, 0);
}

export function applyPose(pose = MANNEQUIN_POSES[Math.max(0, modelPose)][1]) {
  if (modelPose < 0 && modelCustom && arguments.length === 0) {
    engine.HEAPF32.set(modelCustom, pointsOffset);
    engine._cap_model_restore_pose();
    return;
  }
  engine.HEAPF32.set(pose, pointsOffset);
  engine._cap_model_pose();
}

function keepPose() {
  engine._cap_model_save_pose();
  modelCustom = engine.HEAPF32.slice(pointsOffset, pointsOffset + POSE_VALUES);
  modelPose = -1;
}

const posing = () => modelPosing && modelShape === 0;

// Where each joint shows, as x and y in canvas pixels.
function modelJoints() {
  engine.HEAPF32.set(modelView, pointsOffset);
  engine._cap_model_joints();
  return engine.HEAPF32.slice(pointsOffset, pointsOffset + 32);
}

export function drawPoseDots(c) {
  if (!modelShown || app.panelKey !== "model" || !posing()) return;
  const spots = modelJoints();
  const unit = dpr * uiScale();
  for (const joint of POSE_DOTS) {
    const [x, y] = canvasToScreen(spots[joint * 2], spots[joint * 2 + 1]);
    c.beginPath();
    c.arc(x, y, DOT_RADIUS * unit, 0, Math.PI * 2);
    c.fillStyle = joint === modelJoint ? "#D85A30" : "#FFFFFF";
    c.fill();
    c.lineWidth = 2.5 * unit;
    c.strokeStyle = joint === modelJoint ? "#FFFFFF" : "#D85A30";
    c.stroke();
  }
}

function poseDotAt(x, y) {
  const spots = modelJoints();
  const reach = (joint) => {
    const [sx, sy] = canvasToScreen(spots[joint * 2], spots[joint * 2 + 1]);
    return Math.hypot(sx - x, sy - y);
  };
  const nearest = POSE_DOTS.reduce((best, joint) => (reach(joint) < reach(best) ? joint : best));
  return reach(nearest) < DOT_REACH * dpr * uiScale() ? nearest : -1;
}

// Takes the figure guide's pose and place, or the face guide's turn and place.
function matchGuide() {
  if (modelShape === 0 && bodyPlaced()) {
    const points = app.doc.manifest.body;
    applyPose(liftBody(points));
    keepPose();
    const head = Math.hypot(points[2] - points[0], points[3] - points[1]);
    const xs = points.filter((_, i) => i % 2 === 0);
    const ys = points.filter((_, i) => i % 2 === 1);
    modelView[0] = 0;
    modelView[1] = 0;
    modelView[3] = (Math.min(...xs) + Math.max(...xs)) / 2;
    modelView[4] = (Math.min(...ys) + Math.max(...ys)) / 2 + head * 0.05;
    modelView[5] = head * 7.6;
  } else if (modelShape === 1 && facePlaced()) {
    const points = app.doc.manifest.face;
    const [yaw, pitch] = faceTurn(points);
    const length = Math.hypot(points[2] - points[0], points[3] - points[1]);
    modelView[0] = yaw;
    modelView[1] = pitch;
    modelView[3] = (points[0] + points[2]) / 2;
    modelView[4] = (points[1] + points[3]) / 2 + length * 0.19;
    modelView[5] = length * 1.38;
  } else {
    applyPose();
  }
}

export function openModel(shape = modelShape === SCENE ? lastShape : modelShape, match = false) {
  endPoses(true);  // Both draw with the one 3D model.
  setEditingMask(false);
  if (modelView[5] === 0 || (modelShape === SCENE) !== (shape === SCENE)) {
    if (shape === SCENE) lastShape = modelShape;
    modelShape = shape;
    resetModelView();
  }
  modelShape = shape;
  // A reference and a figure each keep a layer, in the artwork they were made in.
  if (modelDoc !== app.doc.id) {
    modelDoc = app.doc.id;
    layerOf.scene = layerOf.model = 0;
  }
  modelLayer = layerOf[shape === SCENE ? "scene" : "model"];
  if (shape === SCENE) modelPosing = false;
  engine._cap_model_shape(shape);
  engine._cap_model_body(modelBody, modelHand);
  if (match) matchGuide();
  else applyPose();
  if (!ensureModelLayer()) return;
  showPanel("model", modelPanel);
  app.guideTouch = modelTouch;
  modelShown = true;
  drawModelLayer();
}

// The model lives on a layer of its own: the one it was drawn on when that's the active layer, or a new one.
function ensureModelLayer() {
  if (modelLayer && activeLayer()?.id === modelLayer) return true;
  const before = activeLayer()?.id;
  addLayer({ name: tr(modelShape === SCENE ? SCENE_KINDS[scene.kind][1] : "3D model") });
  const layer = activeLayer();
  if (!layer || layer.id === before) return false;
  modelLayer = layer.id;
  layerOf[modelShape === SCENE ? "scene" : "model"] = layer.id;
  refreshLayers();
  return true;
}

// While a finger or slider moves the model, a light preview floats over the canvas and the layer
// waits empty; once it settles, the model is drawn into its layer at full size.
function changeModel(now = false) {
  clearTimeout(modelSettle);
  if (now) return drawModelLayer();
  if (!modelLive) {
    modelLive = true;
    engine._cap_clear_layer_pixels(modelLayer);
    // Without a new frame, the figure would also stay on screen where it was.
    queueCompose();
  }
  modelDragging = true;
  showModelPreview();
  if (!modelTouching) modelSettle = setTimeout(drawModelLayer, MODEL_SETTLE_MS);
}

function drawModelLayer() {
  clearTimeout(modelSettle);
  if (!modelLayer || !layerById(modelLayer)) return;
  engine.HEAPF32.set(modelView, pointsOffset);
  engine._cap_model_place(modelLayer, 1);
  modelLive = false;
  modelDragging = false;
  markUnsaved();
  queueCompose();
  drawOverlay();
  refreshLayers();
}

function modelPanel() {
  if (modelShape === SCENE) return scenePanel();
  const tile = ([shape, icon, title]) => h("button", {
    className: shape === modelShape ? "icon-tile on" : "icon-tile", ariaLabel: title,
    onClick: () => {
      if (shape === 5) {
        modelPicker.value = "";
        modelPicker.click();
        return;
      }
      if (modelShare(modelShape) !== modelShare(shape)) modelView[5] = app.canvasHeight * modelShare(shape);
      modelShape = shape;
      engine._cap_model_shape(shape);
      changeModel(true);
      rerender();
    },
  }, svg(icon), h("span", {}, title));
  const applyBody = () => {
    engine._cap_model_body(modelBody, modelHand);
    changeModel(true);
    rerender();
  };
  // Small pictures cut out of one sheet, with a column for each and a row for each body.
  const pictures = (sheet, names, selected, pick) => gap(h("div", { className: "model-pictures", style: { gridTemplateColumns: `repeat(${Math.min(7, names.length)}, 1fr)` } },
    names.map((name, index) => h("button", {
      className: index === selected ? "on" : "", ariaLabel: name, title: name, onClick: () => pick(index),
    }, h("span", { style: {
      backgroundImage: `url(${sheet})`, backgroundSize: `${names.length * 100}% 200%`,
      backgroundPosition: `${index / (names.length - 1) * 100}% ${modelBody * 100}%`,
    } })))));
  const body = h("div", { className: "column" },
    h("div", { className: "title" }, "3D model"),
    gap(h("div", { className: "tile-grid" }, MODEL_SHAPES.map(tile))),
    [0, 1, 6].includes(modelShape) && gap(segmented(["Woman", "Man"], modelBody, (index) => {
      modelBody = index;
      applyBody();
    })));
  if (modelShape === 0) {
    body.append(pictures("model_poses.png", MANNEQUIN_POSES.map(([name]) => name), modelPose, (index) => {
      modelPose = index;
      applyPose();
      changeModel(true);
      rerender();
    }));
    if (bodyPlaced()) {
      body.append(gap(h("div", { className: "chips" }, smallChip("Match my figure guide", false, () => {
        matchGuide();
        changeModel(true);
        rerender();
      }))));
    }
  }
  if (modelShape === 6) {
    body.append(pictures("model_hands.png", HAND_POSES, modelHand, (index) => {
      modelHand = index;
      applyBody();
    }));
  }
  if (modelShape === 1 && facePlaced()) {
    body.append(gap(h("div", { className: "chips" }, smallChip("Match my face guide", false, () => {
      matchGuide();
      changeModel(true);
    }))));
  }
  body.append(...placing());
  return body;
}

// How a model sits on the canvas: its place, size, light, and look.
function placing() {
  const slider = (name, index, low, high) => toolSlider(name, Math.min(100, Math.max(0, Math.round((modelView[index] - low) / (high - low) * 100))), (value) => {
    modelView[index] = low + (high - low) * value / 100;
    changeModel();
  });
  const drag = segmented(modelShape === 0 ? ["Turn", "Move", "Pose"] : ["Turn", "Move"], posing() ? 2 : modelMoving ? 1 : 0, (index) => {
    modelMoving = index === 1;
    modelPosing = index === 2;
    rerender();
    drawOverlay();
  });
  const look = segmented(["Shaded", "Lines"], modelView[8], (index) => {
    modelView[8] = index;
    changeModel(true);
    rerender();
  });
  return [
    modelShape !== SCENE && gap(h("div", { className: "small" }, posing() ? "Drag a dot to pose the figure, or anywhere else to turn it."
      : modelMoving ? "Drag on the canvas to move it." : "Drag on the canvas to turn it.")),
    gap(modelShape === SCENE ? h("div", { className: "slider-pair" }, drag, look) : drag),
    h("div", { className: "slider-pair" }, slider("Size", 5, app.canvasHeight * 0.1, app.canvasHeight * 1.6), slider("Perspective", 2, 0, 1)),
    h("div", { className: "slider-pair" }, slider("Light from", 6, 0, Math.PI * 2), slider("Light height", 7, 0.1, 1.45)),
    modelShape !== SCENE && gap(look),
    gap(h("div", { className: "chips" },
      smallChip("Remove", false, () => {
        const layer = layerById(modelLayer);
        modelLayer = 0;
        closePanel();
        if (layer) deleteLayer(layer);
      }),
      modelShape === SCENE && smallChip("Draw on it in 3D", false, drawOnScene),
      h("span", { className: "grow" }),
      mainChip("Done", () => placeModel()))),
  ];
}

// Turns or moves the model with one finger while its panel is open.
function modelTouch(event, phase) {
  const x = event.clientX * dpr;
  const y = event.clientY * dpr;
  if (phase === "move") {
    const dx = x - app.dragSpot[0];
    const dy = y - app.dragSpot[1];
    if (modelJoint >= 0) {
      engine.HEAPF32.set(modelView, pointsOffset);
      engine._cap_model_drag(modelJoint, toCanvasX(x, y), toCanvasY(x, y));
    } else if (modelMoving && !posing()) {
      modelView[3] += dx / zoom;
      modelView[4] += dy / zoom;
    } else {
      modelView[0] += dx * 0.01 / dpr;
      modelView[1] = Math.min(1.5, Math.max(-1.5, modelView[1] + dy * 0.01 / dpr));
    }
    changeModel();
    if (modelMoving) drawOverlay();
  }
  if (phase === "down") {
    modelTouching = true;
    modelJoint = posing() ? poseDotAt(x, y) : -1;
    if (modelJoint >= 0) drawOverlay();
  }
  if (phase === "up") {
    modelTouching = false;
    if (modelJoint >= 0) {
      keepPose();
      modelJoint = -1;
      rerender();
    }
    changeModel(true);
  }
  app.dragSpot = [x, y];
  return true;
}

// The 3D scene as it stands, drawn with a view into an image.
export function modelImage(view, width, height) {
  engine.HEAPF32.set(view, pointsOffset);
  const address = engine._cap_model_render(width, height);
  const premultiplied = engine.HEAPU8.subarray(address, address + width * height * 4);
  const image = new ImageData(width, height);
  // Canvas images take straight alpha.
  for (let i = 0; i < premultiplied.length; i += 4) {
    const alpha = premultiplied[i + 3];
    if (alpha === 0) continue;
    const lift = 255 / alpha;
    image.data[i] = premultiplied[i] * lift;
    image.data[i + 1] = premultiplied[i + 1] * lift;
    image.data[i + 2] = premultiplied[i + 2] * lift;
    image.data[i + 3] = alpha;
  }
  return image;
}

// Draws a small preview once a frame at most; the overlay places it on the canvas.
function showModelPreview() {
  if (modelQueued) return;
  modelQueued = true;
  requestAnimationFrame(() => {
    modelQueued = false;
    if (app.panelKey !== "model") return;
    // Lighter while dragging, so it keeps up with the finger.
    modelScale = Math.min(1, (modelDragging ? MODEL_DRAG_PREVIEW_SIZE : MODEL_PREVIEW_SIZE) / Math.max(app.canvasWidth, app.canvasHeight));
    modelRendered = [modelView[3], modelView[4]];
    const width = Math.round(app.canvasWidth * modelScale);
    const height = Math.round(app.canvasHeight * modelScale);
    const view = modelView.map((value, index) => (index >= 3 && index <= 5 ? value * modelScale : value));
    const image = modelImage(view, width, height);
    modelCanvas.width = width;
    modelCanvas.height = height;
    modelCanvas.getContext("2d").putImageData(image, 0, 0);
    drawOverlay();
  });
}

export function drawModel(c) {
  if (!modelShown || !modelLive || app.panelKey !== "model" || !modelCanvas.width) return;
  const [a, b, cc, d] = viewLinear();
  c.save();
  c.setTransform(a, cc, b, d, app.panX, app.panY);
  // The last frame slides to wherever the model has moved since it was drawn.
  c.translate(modelView[3] - modelRendered[0], modelView[4] - modelRendered[1]);
  c.scale(1 / modelScale, 1 / modelScale);
  c.imageSmoothingEnabled = true;
  c.drawImage(modelCanvas, 0, 0);
  c.restore();
}

export function hideModel() {
  app.guideTouch = null;
  modelTouching = false;
  // A model still moving lands where it is.
  if (modelLive) drawModelLayer();
  modelShown = false;
}

// Leaves the model on its layer. Opening 3D again with that layer active keeps editing it.
function placeModel() {
  closePanel();
}

export async function importModel(file) {
  if (!file) return;
  const bytes = new Uint8Array(await file.arrayBuffer());
  const address = engine._malloc(bytes.length + 1);
  engine.HEAPU8.set(bytes, address);
  const loaded = engine._cap_model_load_obj(address, bytes.length) === 1;
  engine._free(address);
  if (!loaded) {
    say("Couldn't read this model. Pick an .obj file.");
    return;
  }
  modelShape = 5;
  if (modelView[5] === 0) resetModelView();
  modelView[5] = app.canvasHeight * 0.6;
  if (app.panelKey === "model") {
    changeModel(true);
    rerender();
  } else {
    openModel(5);
  }
}
