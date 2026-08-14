#pragma once

// Types used by function signatures must live in a header so Arduino's
// auto-generated prototypes can see them before the sketch body.
enum AccentType {
  ACC_NONE,
  ACC_ACUTE,
  ACC_GRAVE,
  ACC_CARON,
  ACC_CIRC,
  ACC_TILDE,
  ACC_RING,
  ACC_CEDILLA
};
