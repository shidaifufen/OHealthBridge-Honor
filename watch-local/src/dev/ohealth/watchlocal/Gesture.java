package dev.ohealth.watchlocal;

/** Gesture types the wrist-motion sensor can recognise. */
enum Gesture {
    /** Two alternating lateral bursts left-right-left-right (the original double-shake). */
    DOUBLE_SHAKE,
    /** Single sharp downward wrist flick (like shaking water off). */
    FLICK_DOWN,
    /** Palm flip: face-up to face-down or vice versa within 600 ms. */
    FLIP,
}
