package de.themepark.coasters.sign;

import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;

import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A parsed action sign. Line 1 is the TrainCarts header, e.g. {@code [train]}, {@code [+train]}, {@code [!cart:lr]},
 * {@code [train Intercity*]}; line 2 the action type (plus optional words), lines 3 and 4 the parameters.
 */
public final class SignData {
    public enum Target { TRAIN, CART }
    public enum Power { NORMAL, ALWAYS, INVERTED, OFF, ON_PULSE, OFF_PULSE, CHANGE }

    private static final Pattern HEADER = Pattern.compile(
            "^\\[(\\+|!|-|/\\\\|/|\\\\)?(train|cart|t|c)(:[a-z*]+)?(\\s+[^\\]]+)?]$", Pattern.CASE_INSENSITIVE);

    public final String[] lines;
    public final Target target;
    public final Power power;
    public final String directions;   // null = default behaviour
    public final String remote;       // remote control train pattern or null
    public final String type;
    public final String[] typeArgs;   // words after the type on line 2
    public final Block block;         // null for virtual node signs
    public final BlockFace facing;    // direction the sign text faces (physical signs)

    private SignData(String[] lines, Target target, Power power, String directions, String remote, String type,
                     String[] typeArgs, Block block, BlockFace facing) {
        this.lines = lines;
        this.target = target;
        this.power = power;
        this.directions = directions;
        this.remote = remote;
        this.type = type;
        this.typeArgs = typeArgs;
        this.block = block;
        this.facing = facing;
    }

    public static boolean isHeader(String line) {
        return line != null && HEADER.matcher(line.trim()).matches();
    }

    public static SignData parse(String[] raw, Block block, BlockFace facing) {
        String[] lines = new String[4];
        for (int i = 0; i < 4; i++) lines[i] = i < raw.length && raw[i] != null ? raw[i].trim() : "";
        Matcher m = HEADER.matcher(lines[0]);
        if (!m.matches()) return null;
        String mod = m.group(1) == null ? "" : m.group(1);
        Power power = switch (mod) {
            case "+" -> Power.ALWAYS;
            case "!" -> Power.INVERTED;
            case "-" -> Power.OFF;
            case "/" -> Power.ON_PULSE;
            case "\\" -> Power.OFF_PULSE;
            case "/\\" -> Power.CHANGE;
            default -> Power.NORMAL;
        };
        String t = m.group(2).toLowerCase(Locale.ROOT);
        Target target = t.startsWith("c") ? Target.CART : Target.TRAIN;
        String dirs = m.group(3) == null ? null : m.group(3).substring(1).toLowerCase(Locale.ROOT);
        String remote = m.group(4) == null ? null : m.group(4).trim();
        String[] words = lines[1].trim().split("\\s+");
        String type = words.length == 0 ? "" : words[0].toLowerCase(Locale.ROOT);
        String[] typeArgs = words.length > 1 ? Arrays.copyOfRange(words, 1, words.length) : new String[0];
        return new SignData(lines, target, power, dirs, remote, type, typeArgs, block, facing);
    }

    public boolean isVirtual() { return block == null; }
    public boolean isRemote() { return remote != null && !remote.isEmpty(); }
    public boolean isPulse() { return power == Power.ON_PULSE || power == Power.OFF_PULSE || power == Power.CHANGE; }

    public String line(int i) { return i < lines.length ? lines[i] : ""; }

    /** Line 3 and 4 split into words. */
    public String[] words(int line) {
        String l = line(line).trim();
        return l.isEmpty() ? new String[0] : l.split("[\\s,]+");
    }

    public String word(int line, int idx, String def) {
        String[] w = words(line);
        return idx < w.length ? w[idx] : def;
    }

    public String typeArg(int idx, String def) { return idx < typeArgs.length ? typeArgs[idx] : def; }

    @Override public String toString() { return String.join(" | ", lines); }
}
