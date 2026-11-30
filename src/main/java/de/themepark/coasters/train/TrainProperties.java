package de.themepark.coasters.train;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/** Behaviour switches of a train (comparable to TrainCarts train properties). */
public final class TrainProperties {
    public boolean gravity = true;
    public boolean friction = true;
    public double gravityFactor = 1.0;
    public double frictionFactor = 1.0;
    public double maxSpeed;
    public boolean playerEnter = true;
    public boolean playerExit = true;
    public boolean keepChunksLoaded = true;
    public final Set<String> tags = new LinkedHashSet<>();
    public String destination;
    /** Waiter: keep at least this distance (blocks) to the train ahead, 0 = off. */
    public double waitDistance = 0;

    public TrainProperties(double maxSpeed) { this.maxSpeed = maxSpeed; }

    public boolean hasTag(String t) {
        if (t.equals("*")) return true;
        String l = t.toLowerCase(Locale.ROOT);
        if (l.endsWith("*")) {
            String p = l.substring(0, l.length() - 1);
            for (String s : tags) if (s.startsWith(p)) return true;
            return false;
        }
        return tags.contains(l);
    }

    /** Applies "property" values. Returns an error text or null. */
    public String set(String key, String value) {
        String v = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        switch (key.toLowerCase(Locale.ROOT)) {
            case "gravity" -> { if (isBool(v)) gravity = bool(v); else gravityFactor = Double.parseDouble(v); }
            case "friction" -> { if (isBool(v)) friction = bool(v); else frictionFactor = Double.parseDouble(v); }
            case "slowdown" -> {
                switch (v) {
                    case "none", "false", "off" -> { gravity = false; friction = false; }
                    case "gravity" -> { gravity = true; friction = false; }
                    case "friction" -> { gravity = false; friction = true; }
                    default -> { gravity = true; friction = true; }
                }
            }
            case "maxspeed", "speedlimit" -> maxSpeed = de.themepark.coasters.util.MathUtil.parseSpeed(v, maxSpeed);
            case "playerenter", "enter" -> playerEnter = bool(v);
            case "playerexit", "exit" -> playerExit = bool(v);
            case "keepchunksloaded", "keepchunks" -> keepChunksLoaded = bool(v);
            case "addtag", "tag" -> tags.add(v);
            case "remtag", "removetag" -> tags.remove(v);
            case "cleartags" -> tags.clear();
            case "destination", "dest" -> destination = v.isEmpty() || v.equals("none") ? null : value.trim();
            case "waitdistance", "waiter" -> waitDistance = Double.parseDouble(v);
            default -> { return "Unbekannte Eigenschaft: " + key; }
        }
        return null;
    }

    private static boolean isBool(String v) { return v.equals("true") || v.equals("false") || v.equals("on") || v.equals("off") || v.equals("yes") || v.equals("no"); }
    private static boolean bool(String v) { return v.equals("true") || v.equals("on") || v.equals("yes") || v.equals("ja") || v.equals("1"); }

    public static final String[] KEYS = {"gravity", "friction", "slowdown", "maxspeed", "playerenter", "playerexit",
            "keepchunksloaded", "addtag", "remtag", "cleartags", "destination", "waitdistance"};
}
