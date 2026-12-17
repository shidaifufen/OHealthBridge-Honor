package dev.ohealth.bridge;

/** Honor YOYO and device center adapter, with optional Bluetooth voice relay. */
public final class MijiaHookEntry extends HookEntry {
    @Override protected boolean full() { return false; }
    @Override protected boolean forwarding() { return false; }
}
