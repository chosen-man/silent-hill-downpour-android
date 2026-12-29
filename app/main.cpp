// Entry point: REX_DEFINE_APP registers SDL_main-compatible app factory.
#include "shd_pch.h"  // PPCImageConfig (generated)
#include "shd_app.h"

#include <jni.h>
#include <rex/perf/frame_rate.h>

REX_DEFINE_APP(shd, ShdApp::Create)

// Frame counters for the launcher's FPS overlay: {guest VdSwap count, host presents}.
// Both come from rexruntime (rex::perf) — no extra SDK patch needed.
extern "C" JNIEXPORT jlongArray JNICALL
Java_com_fspores_downpour_GameActivity_nativeFrameCounters(JNIEnv* env, jobject) {
  jlong values[2];
  values[0] = static_cast<jlong>(rex::perf::GetGuestSwapCount());
  values[1] = static_cast<jlong>(rex::perf::GetPresentStats().presents.load(std::memory_order_relaxed));
  jlongArray arr = env->NewLongArray(2);
  if (arr != nullptr) env->SetLongArrayRegion(arr, 0, 2, values);
  return arr;
}

// Current dynamic-resolution percent (100 = full 720p) for the launcher's band diagnostics.
extern "C" JNIEXPORT jint JNICALL
Java_com_fspores_downpour_GameActivity_nativeDrsPercent(JNIEnv*, jobject) {
  return jint(rex::perf::GetRenderInfo().percent);
}

// ---- Touch controls: a virtual Xbox-layout gamepad (SDL virtual joystick, VID/PID 0x1209/0xDF03 ----
// ---- like the DBZ3/DarkSoulsAndroid touch pad, which the SDL input driver merges into Player 1) ----
// The Java overlay (TouchControlsView) writes axes/buttons here; the game sees an ordinary pad.
#include <SDL3/SDL.h>
#include <mutex>

namespace {
std::mutex g_touch_mu;
SDL_JoystickID g_touch_id = 0;
SDL_Joystick* g_touch_joy = nullptr;

// Button order = SDL_GamepadButton order (SOUTH..DPAD_RIGHT) -> button_mask bits 0..14; axes 0..5.
constexpr Uint16 kTouchButtons = 15;   // SOUTH EAST WEST NORTH BACK GUIDE START LSTICK RSTICK LSB RSB DPAD_UP DOWN LEFT RIGHT
constexpr Uint16 kTouchAxes = 6;       // LEFTX LEFTY RIGHTX RIGHTY LEFT_TRIGGER RIGHT_TRIGGER
}  // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_fspores_downpour_TouchControlsView_nativeAttach(JNIEnv*, jclass) {
    std::lock_guard<std::mutex> lock(g_touch_mu);
    if (g_touch_joy && SDL_JoystickConnected(g_touch_joy)) return JNI_TRUE;
    if (!SDL_WasInit(SDL_INIT_GAMEPAD)) {
        if (!SDL_InitSubSystem(SDL_INIT_GAMEPAD)) return JNI_FALSE;
    }
    SDL_VirtualJoystickDesc desc;
    SDL_zero(desc);
    SDL_INIT_INTERFACE(&desc);
    desc.type = SDL_JOYSTICK_TYPE_GAMEPAD;
    desc.vendor_id = 0x1209;
    desc.product_id = 0xDF03;
    desc.naxes = kTouchAxes;
    desc.nbuttons = kTouchButtons;
    desc.nhats = 0;
    desc.button_mask = (1u << kTouchButtons) - 1;
    desc.axis_mask = (1u << kTouchAxes) - 1;
    desc.name = "SHD Touch Controls";
    SDL_JoystickID id = SDL_AttachVirtualJoystick(&desc);
    if (!id) return JNI_FALSE;
    g_touch_joy = SDL_OpenJoystick(id);
    g_touch_id = g_touch_joy ? id : 0;
    return g_touch_joy ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_fspores_downpour_TouchControlsView_nativeDetach(JNIEnv*, jclass) {
    std::lock_guard<std::mutex> lock(g_touch_mu);
    if (g_touch_joy) { SDL_CloseJoystick(g_touch_joy); g_touch_joy = nullptr; }
    if (g_touch_id) { SDL_DetachVirtualJoystick(g_touch_id); g_touch_id = 0; }
}

extern "C" JNIEXPORT void JNICALL
Java_com_fspores_downpour_TouchControlsView_nativeAxis(JNIEnv*, jclass, jint axis, jfloat value) {
    std::lock_guard<std::mutex> lock(g_touch_mu);
    if (!g_touch_joy) return;
    float v = value < -1.f ? -1.f : (value > 1.f ? 1.f : value);
    SDL_SetJoystickVirtualAxis(g_touch_joy, axis, (Sint16)lrintf(v * 32767.f));
}

extern "C" JNIEXPORT void JNICALL
Java_com_fspores_downpour_TouchControlsView_nativeButton(JNIEnv*, jclass, jint button, jboolean down) {
    std::lock_guard<std::mutex> lock(g_touch_mu);
    if (!g_touch_joy) return;
    SDL_SetJoystickVirtualButton(g_touch_joy, button, down == JNI_TRUE);
}
