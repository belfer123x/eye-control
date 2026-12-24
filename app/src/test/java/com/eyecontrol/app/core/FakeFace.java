package com.eyecontrol.app.core;

import java.util.HashMap;
import java.util.Map;

/** A face as the camera would report it, for tests outside this package. */
public final class FakeFace {
    public final float[] x, y;
    public final Map<String, Float> blend = new HashMap<>();

    public FakeFace(double yawDeg, double pitchDeg, float eyesClosed) {
        SyntheticFace f = SyntheticFace.head(yawDeg, pitchDeg);
        x = f.x;
        y = f.y;
        blend.put("eyeBlinkRight", eyesClosed);
        blend.put("eyeBlinkLeft", eyesClosed);
    }
}
