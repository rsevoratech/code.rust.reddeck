package com.rsevora.reddeck;

/** Whether the pointer goes where the phone points, however it is held. */
final class TestAim {
    static void run() {
        double s = Math.sqrt(.5);
        float[] flat = {0, 0, 1}, tilted = {0, (float) s, (float) s}, side90 = {(float) s, 0, (float) s}, edge = {1, 0, 0};
        // Turning to the right is against the way angles are counted around up.
        dir("lying flat, turned right", Aim.turn(new float[] {0, 0, -1}, flat, 0), 1, 0);
        dir("lying flat, tip raised", Aim.turn(new float[] {1, 0, 0}, flat, 0), 0, -1);
        dir("held slanted, turned right", Aim.turn(new float[] {0, (float) -s, (float) -s}, tilted, 0), 1, 0);
        dir("held slanted, tip lowered", Aim.turn(new float[] {-1, 0, 0}, tilted, 0), 0, 1);
        dir("rolling it alone moves nothing", Aim.turn(new float[] {0, 1, 0}, flat, 0), 0, 0);
        // Sideways, its left edge up: the screen's right edge is where the phone's lower end is.
        dir("sideways, turned right", Aim.turn(new float[] {(float) -s, 0, (float) -s}, side90, 1), 1, 0);
        dir("sideways, tip raised", Aim.turn(new float[] {0, -1, 0}, side90, 1), 0, -1);
        dir("sideways the other way, tip raised", Aim.turn(new float[] {0, 1, 0}, flat, 3), 0, -1);
        dir("on its edge nothing jumps", Aim.turn(new float[] {0, 5, 0}, edge, 0), 0, 0);
        TestPhone.check("trembling is held back, quick goes further", Aim.gain(.018f) == 0 && Aim.gain(.021f) < .03f && Aim.gain(.1f) < Aim.gain(.6f) && Aim.gain(9) < 1.4f);
    }

    private static void dir(String what, float[] is, float x, float y) {
        TestPhone.check(what, Math.abs(is[0] - x) < .01 && Math.abs(is[1] - y) < .01);
    }
}
