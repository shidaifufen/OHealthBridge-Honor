package dev.ohealth.watchlocal;

/** Gesture types the wrist-motion sensor can recognise. */
enum Gesture {
    /** Two alternating lateral bursts left-right-left-right (the original double-shake). */
    DOUBLE_SHAKE,
    /** Single sharp downward wrist flick (like shaking water off). */
    FLICK_DOWN,
    FLIP,
    FLIP_DOWN,
    PINCH;

    boolean isFlip() { return this == FLIP || this == FLIP_DOWN; }
}
