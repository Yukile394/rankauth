package com.rankauth.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Builds every player-facing component of the auth flow: per-character colour
 * gradients plus an optional custom text shadow.
 *
 * The custom shadow colour is a Minecraft 1.21.4+ text style that needs an
 * Adventure version containing ShadowColor. It is looked up reflectively so the
 * plugin still loads on older APIs; there the vanilla shadow is used unchanged.
 */
public final class Ui {

    public enum Tone {
        BRAND(0xFF9A3C, 0xFF6FA5),
        INFO(0xF4F6FA, 0xB8C4D9),
        SUCCESS(0x8CF0B0, 0x3FC585),
        WARN(0xFFD27A, 0xF29B3E),
        ERROR(0xFF8A8A, 0xE04B4B);

        final int from;
        final int to;

        Tone(int from, int to) {
            this.from = from;
            this.to = to;
        }
    }

    private static final Logger LOG = Logger.getLogger("RankAuth");
    private static final int SEPARATOR = 0x7F8794;
    private static final int SHADOW_ARGB = (int) 0xCC141414L;
    private static final Pattern LEGACY_CODES = Pattern.compile("&#[0-9A-Fa-f]{6}|\u00A7.");
    private static final Style SHADOW = buildShadow();
    private static volatile boolean shadowEnabled = true;

    private Ui() {
    }

    /** config.yml style.text-shadow: when false every component keeps the vanilla shadow. */
    public static void setShadowEnabled(boolean enabled) {
        shadowEnabled = enabled;
    }

    private static Style buildShadow() {
        try {
            Class<?> shadowClass = Class.forName("net.kyori.adventure.text.format.ShadowColor");
            Object shadow = null;
            for (Method m : shadowClass.getMethods()) {
                if (m.getName().equals("shadowColor") && Modifier.isStatic(m.getModifiers())
                        && m.getParameterCount() == 1 && m.getParameterTypes()[0] == int.class) {
                    shadow = m.invoke(null, SHADOW_ARGB);
                    break;
                }
            }
            if (shadow == null) throw new NoSuchMethodException("ShadowColor.shadowColor(int)");

            Style.Builder builder = Style.style();
            boolean applied = false;
            for (Method m : Style.Builder.class.getMethods()) {
                if (m.getName().equals("shadowColor") && m.getParameterCount() == 1
                        && m.getParameterTypes()[0].isInstance(shadow)) {
                    m.invoke(builder, shadow);
                    applied = true;
                    break;
                }
            }
            if (!applied) throw new NoSuchMethodException("Style.Builder.shadowColor(ShadowColor)");
            return builder.build();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            LOG.info("Custom text shadow is not supported by this Adventure version; the vanilla shadow is used.");
            return Style.empty();
        }
    }

    // ---- text helpers ----

    public static String strip(String input) {
        if (input == null) return "";
        return LEGACY_CODES.matcher(input).replaceAll("");
    }

    public static String fill(String text, String... keyValues) {
        String out = text;
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            out = out.replace("{" + keyValues[i] + "}", keyValues[i + 1]);
        }
        return out;
    }

    private static int lerp(int a, int b, float t) {
        int r = Math.round(((a >> 16) & 0xFF) + (((b >> 16) & 0xFF) - ((a >> 16) & 0xFF)) * t);
        int g = Math.round(((a >> 8) & 0xFF) + (((b >> 8) & 0xFF) - ((a >> 8) & 0xFF)) * t);
        int bl = Math.round((a & 0xFF) + ((b & 0xFF) - (a & 0xFF)) * t);
        return (r << 16) | (g << 8) | bl;
    }

    /** Colours every visible character along the tone's two-stop gradient. */
    public static Component gradient(String text, Tone tone) {
        int[] codePoints = text.codePoints().toArray();
        int visible = 0;
        for (int cp : codePoints) {
            if (!Character.isWhitespace(cp)) visible++;
        }
        int denominator = Math.max(1, visible - 1);
        int index = 0;
        TextComponent.Builder builder = Component.text();
        for (int cp : codePoints) {
            String s = new String(Character.toChars(cp));
            if (Character.isWhitespace(cp)) {
                builder.append(Component.text(s));
                continue;
            }
            float t = visible <= 1 ? 0f : (float) index / denominator;
            index++;
            builder.append(Component.text(s, TextColor.color(lerp(tone.from, tone.to, t))));
        }
        return builder.build();
    }

    private static Component shade(Component content) {
        if (!shadowEnabled || SHADOW.isEmpty()) return content;
        return Component.empty().style(SHADOW).append(content);
    }

    private static Component multiline(String text, Tone tone) {
        String[] parts = text.split("\n", -1);
        TextComponent.Builder builder = Component.text();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) builder.append(Component.newline());
            builder.append(gradient(parts[i], tone));
        }
        return builder.build();
    }

    // ---- ready-made layouts ----

    /** One chat line: gradient prefix, muted separator, gradient body. */
    public static Component chat(String prefix, String body, Tone tone) {
        return shade(Component.text()
                .append(gradient(prefix, Tone.BRAND))
                .append(Component.text(" \u203A ", TextColor.color(SEPARATOR)))
                .append(multiline(body, tone))
                .build());
    }

    /** Disconnect screen: brand line, blank line, then the body. */
    public static Component kickScreen(String prefix, String body, Tone tone) {
        return shade(Component.text()
                .append(gradient(prefix, Tone.BRAND))
                .append(Component.newline())
                .append(Component.newline())
                .append(multiline(body, tone))
                .build());
    }

    public static Component headline(String text) {
        return shade(gradient(text, Tone.BRAND));
    }

    public static Component plainLine(String text, Tone tone) {
        return shade(multiline(text, tone));
    }

    /** Subtitle / instruction line: every part but the last in INFO, the last (the command) in BRAND. */
    public static Component instruction(List<String> parts) {
        TextComponent.Builder builder = Component.text();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) builder.append(Component.space());
            builder.append(gradient(parts.get(i), i == parts.size() - 1 ? Tone.BRAND : Tone.INFO));
        }
        return shade(builder.build());
    }
}
