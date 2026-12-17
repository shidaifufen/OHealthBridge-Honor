package dev.ohealth.bridge;

/** Shared entry point for the Honor forwarding builds. */
public class ForwardingHookEntry extends HookEntry {
    @Override protected boolean full() { return false; }
    @Override protected boolean mijia() { return false; }

    public static final class WithMijia extends ForwardingHookEntry {
        @Override protected boolean mijia() { return true; }
    }
}
