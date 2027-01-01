#pragma once

#include "human.h"
#include "scene.h"

namespace cappuccino {

// Someone with clothes on. What hugs the body is cut from its own skin, and what hangs, such as a
// skirt or a cape, is cloth that falls until it rests on them.
HumanMesh dressed(const HumanForm& form, const ScenePlan& plan, bool grounded, bool fine);

}  // namespace cappuccino
