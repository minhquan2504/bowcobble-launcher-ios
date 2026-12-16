package net.kdt.pojavlaunch;

import java.util.Arrays;

/** Minecraft 1.21.1 supports one quick play target. Keep explicit choices and demo sessions. */
final class BowQuickPlay {
    static String[] arguments(String directory, String[] args) {
        if (!"BowCobbleLite".equals(directory)) return args;
        for (String arg : args) {
            if ("--demo".equals(arg) || "--server".equals(arg) || "--quickPlaySingleplayer".equals(arg)
                    || "--quickPlayMultiplayer".equals(arg) || "--quickPlayRealms".equals(arg)) return args;
        }
        String[] connected = Arrays.copyOf(args, args.length + 2);
        connected[args.length] = "--quickPlayMultiplayer";
        connected[args.length + 1] = "play.bowcobble.io.vn:25568";
        return connected;
    }
}
