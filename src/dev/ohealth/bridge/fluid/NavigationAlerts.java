package dev.ohealth.bridge.fluid;

/** Navigation events, not numeric refreshes. No replay or retroactive alert. */
final class NavigationAlerts {
    static boolean update(boolean previous,int oldAngle,int angle,int oldMeters,int meters,int oldBucket,int bucket,boolean wasOffRoute,boolean offRoute){
        if(!previous)return false;
        if(offRoute)return !wasOffRoute;
        if(wasOffRoute)return false;
        if(angle!=oldAngle)return true;
        return oldMeters>=0&&meters>=0&&meters<=oldMeters+30&&bucket>oldBucket;
    }
}
