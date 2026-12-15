package dev.ohealth.bridge.audio;

import android.os.OutcomeReceiver;
import android.telecom.CallAudioState;
import android.telecom.CallEndpoint;
import android.telecom.CallEndpointException;
import android.telecom.InCallService;
import android.util.Log;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import io.github.libxposed.api.XposedModule;

/** Loaded only on API 34+. Public Telecom endpoints supplement the legacy watch wire format. */
final class ModernCallEndpoints {
    private static volatile List<CallEndpoint> available = Collections.emptyList();
    private static volatile CallEndpoint current;
    private static volatile boolean muted;
    interface StateListener { void changed(InCallService service, CallAudioState state); }

    static void install(XposedModule module, Class<?> serviceClass, StateListener listener) {
        hook(module, serviceClass, "onAvailableCallEndpointsChanged", List.class, (service, value) -> {
            available = new ArrayList<>((List<CallEndpoint>)value);
            emit(service, listener);
        });
        hook(module, serviceClass, "onCallEndpointChanged", CallEndpoint.class, (service, value) -> {
            current = (CallEndpoint)value;
            emit(service, listener);
        });
        hook(module, serviceClass, "onMuteStateChanged", boolean.class, (service, value) -> {
            muted = (Boolean)value;
            emit(service, listener);
        });
        try {
            module.hook(serviceClass.getMethod("onDestroy")).intercept(chain -> {
                if(serviceClass.isInstance(chain.getThisObject())){
                    available = Collections.emptyList(); current = null; muted = false;
                }
                return chain.proceed();
            });
        } catch (Throwable t) { module.log(Log.WARN, AudioBridgeConstants.TAG, "Endpoint cleanup hook unavailable", t); }
    }
    interface Event { void accept(InCallService service, Object value); }
    private static void hook(XposedModule module, Class<?> cls, String name, Class<?> arg, Event event) {
        try {
            module.hook(cls.getMethod(name, arg)).intercept(chain -> {
                Object result = chain.proceed();
                if(!cls.isInstance(chain.getThisObject()))return result;
                try { event.accept((InCallService)chain.getThisObject(), chain.getArg(0)); }
                catch (Throwable t) { module.log(Log.WARN, AudioBridgeConstants.TAG, name + " bridge callback failed", t); }
                return result;
            });
        } catch (Throwable t) { module.log(Log.WARN, AudioBridgeConstants.TAG, name + " unavailable", t); }
    }
    private static int route(int type) {
        switch (type) {
            case CallEndpoint.TYPE_EARPIECE: return CallAudioState.ROUTE_EARPIECE;
            case CallEndpoint.TYPE_SPEAKER: return CallAudioState.ROUTE_SPEAKER;
            case CallEndpoint.TYPE_BLUETOOTH: return CallAudioState.ROUTE_BLUETOOTH;
            case CallEndpoint.TYPE_WIRED_HEADSET: return CallAudioState.ROUTE_WIRED_HEADSET;
            case CallEndpoint.TYPE_STREAMING: return CallAudioState.ROUTE_STREAMING;
            default: return 0;
        }
    }
    private static void emit(InCallService service, StateListener listener) {
        CallEndpoint endpoint = current;
        if (endpoint == null) return;
        int mask = 0;
        for (CallEndpoint candidate : available) mask |= route(candidate.getEndpointType());
        int active = route(endpoint.getEndpointType());
        if (active == 0) return;
        mask |= active;
        CallAudioState state = new CallAudioState(muted, active, mask);
        // The legacy public snapshot retains Bluetooth addresses that endpoints intentionally omit.
        CallAudioState legacy = service.getCallAudioState();
        if (legacy != null) {
            try {
                state = CallAudioState.class.getConstructor(boolean.class, int.class, int.class,
                        android.bluetooth.BluetoothDevice.class, java.util.Collection.class).newInstance(
                        muted, active, mask, legacy.getActiveBluetoothDevice(), legacy.getSupportedBluetoothDevices());
            } catch (ReflectiveOperationException ignored) {}
        }
        listener.changed(service, state);
    }
    static boolean request(XposedModule module, InCallService service, int wantedRoute, String mac, Runnable fallback) {
        // Public CallEndpoint has no Bluetooth MAC. Addressed Bluetooth requests must use requestBluetoothAudio.
        if (wantedRoute == CallAudioState.ROUTE_BLUETOOTH && mac != null && !mac.isEmpty()) return false;
        CallEndpoint selected = null;
        for (CallEndpoint endpoint : available) {
            if (route(endpoint.getEndpointType()) != wantedRoute) continue;
            if (selected != null) return false; // Never choose arbitrarily among two Bluetooth endpoints.
            selected = endpoint;
        }
        if (selected == null) return false;
        service.requestCallEndpointChange(selected, service.getMainExecutor(), new OutcomeReceiver<Void, CallEndpointException>() {
            @Override public void onResult(Void value) {
                module.log(Log.INFO, AudioBridgeConstants.TAG, "Telecom endpoint change accepted");
            }
            @Override public void onError(CallEndpointException error) {
                module.log(Log.WARN, AudioBridgeConstants.TAG, "Telecom endpoint change rejected", error);
                fallback.run();
            }
        });
        return true;
    }
}
