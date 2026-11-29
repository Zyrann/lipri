package com.lirpri.ui.draw;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The drawing toolkit of the interface (UI.md section 4): flat rectangles, 1 pixel borders, the Minecraft font in its two sizes (1x and an exactly doubled 2x) and
 * bold, numbers in equal-width digits, item icons. Everything is in WHOLE GUI PIXELS: nothing is ever drawn between two pixels, so every edge is exactly as sharp
 * as the game's own interface at every GUI scale. No blur, no gradient, no rounding, no shadow except the font's own.
 *
 * <p>The same toolkit draws a screen (the scaled GUI), the HUD, and the toasts (raw window pixels, where {@link #scaled} multiplies by a
 * WHOLE number so the grid stays whole). {@link #alpha} fades everything drawn after it (the 120 ms opening of a screen, a toast arriving).
 */
public final class Px {
    public static final int LOGO_SIZE = 16;
    private static final Identifier LOGO = Identifier.of("lipri", "textures/gui/icon.png");
    private final DrawContext c;
    private final TextRenderer tr = MinecraftClient.getInstance().textRenderer;
    private double alpha = 1;
    private int clipDepth;
    private static final Map<Item, ItemStack> STACKS = new HashMap<>();
    private static int digitCell = -1;

    public Px(DrawContext c) {
        this.c = c;
    }

    public DrawContext ctx() {
        return c;
    }

    /** Fades everything drawn from now on (0..1). */
    public Px alpha(double a) {
        this.alpha = Math.max(0, Math.min(1, a));
        return this;
    }

    private int a(int color) {
        return Pal.mulAlpha(color, alpha);
    }

    // ---------------------------------------------------------------- transforms

    /** Draw the following in units of {@code k} real pixels (k a whole number): the HUD and the toasts draw on raw window pixels. */
    public void scaled(int k) {
        c.getMatrices().push();
        c.getMatrices().scale(k, k, 1f);
    }

    public void endScaled() {
        c.getMatrices().pop();
    }

    /** Draw the following {@code z} units nearer the viewer (a tooltip above everything, the count above an item). */
    public void raise(float z) {
        c.getMatrices().push();
        c.getMatrices().translate(0f, 0f, z);
    }

    public void lower() {
        c.getMatrices().pop();
    }

    public void flush() {
        c.draw();
    }

    /** Yarn 1.21.1 DrawContext draws the texture at its native size. ResourceTexture defaults to nearest filtering. */
    public void logo(int x, int y) {
        c.draw();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        c.setShaderColor(1f, 1f, 1f, (float) alpha);
        try {
            c.drawTexture(LOGO, x, y, 0f, 0f, LOGO_SIZE, LOGO_SIZE, LOGO_SIZE, LOGO_SIZE);
        } finally {
            c.setShaderColor(1f, 1f, 1f, 1f);
            RenderSystem.disableBlend();
        }
    }

    // ---------------------------------------------------------------- shapes

    public void fill(int x, int y, int w, int h, int argb) {
        argb = a(argb);
        if (w > 0 && h > 0 && Pal.alpha(argb) > 0) c.fill(x, y, x + w, y + h, argb);
    }

    public void fill(com.lirpri.ui.core.Box b, int argb) {
        fill(b.x(), b.y(), b.w(), b.h(), argb);
    }

    /** A 1 pixel outline INSIDE the rectangle. */
    public void border(int x, int y, int w, int h, int argb) {
        if (w < 2 || h < 2) return;
        fill(x, y, w, 1, argb);
        fill(x, y + h - 1, w, 1, argb);
        fill(x, y + 1, 1, h - 2, argb);
        fill(x + w - 1, y + 1, 1, h - 2, argb);
    }

    // ---------------------------------------------------------------- clipping (screens only: the scissor is in GUI pixels)

    public void clip(int x, int y, int w, int h) {
        c.draw();
        c.enableScissor(x, y, x + Math.max(0, w), y + Math.max(0, h));
        clipDepth++;
    }

    public void unclip() {
        if (clipDepth == 0) return;
        c.draw(); // what was drawn inside the clip is flushed while the clip is still on
        c.disableScissor();
        clipDepth--;
    }

    // ---------------------------------------------------------------- text

    public int width(String s) {
        return tr.getWidth(s);
    }

    public int widthBold(String s) {
        return tr.getWidth(Text.literal(s).formatted(Formatting.BOLD));
    }

    /** Draws at x, y (y = the top of the 8 pixel text box). Returns the width. */
    public int text(String s, int x, int y, int color, boolean shadow) {
        color = a(color);
        if (Pal.alpha(color) >= 4) c.drawText(tr, s, x, y, color, shadow);
        return width(s);
    }

    public int bold(String s, int x, int y, int color, boolean shadow) {
        color = a(color);
        if (Pal.alpha(color) >= 4) c.drawText(tr, Text.literal(s).formatted(Formatting.BOLD), x, y, color, shadow);
        return widthBold(s);
    }

    public int textRight(String s, int rightX, int y, int color, boolean shadow) {
        int w = width(s);
        text(s, rightX - w, y, color, shadow);
        return w;
    }

    public int boldRight(String s, int rightX, int y, int color, boolean shadow) {
        int w = widthBold(s);
        bold(s, rightX - w, y, color, shadow);
        return w;
    }

    /** The second size: exactly twice as big (every big pixel is a 2 x 2 block of GUI pixels). */
    public int text2x(String s, int x, int y, int color, boolean shadow) {
        color = a(color);
        if (Pal.alpha(color) >= 4) {
            MatrixStack m = c.getMatrices();
            m.push();
            m.translate(x, y, 0f); // translate first: the text starts on exactly this pixel, odd or even
            m.scale(2f, 2f, 1f);
            c.drawText(tr, s, 0, 0, color, shadow);
            m.pop();
        }
        return width(s) * 2;
    }

    public int width2x(String s) {
        return width(s) * 2;
    }

    /** The cell every digit takes: the widest digit of the font, so columns of numbers line up. */
    private int cell() {
        if (digitCell < 0) {
            int w = 0;
            for (char ch = '0'; ch <= '9'; ch++) w = Math.max(w, tr.getWidth(String.valueOf(ch)));
            digitCell = w;
        }
        return digitCell;
    }

    private int advance(char ch) {
        return ch >= '0' && ch <= '9' ? cell() : tr.getWidth(String.valueOf(ch));
    }

    /** Width of a number written with equal-width digits. */
    public int numWidth(String s) {
        int w = 0;
        for (int i = 0; i < s.length(); i++) w += advance(s.charAt(i));
        return w;
    }

    /** Draws {@code s} so that its LAST character ends at rightX, every digit in the same width cell (so "1" and "8" line up in a column). */
    public void num(String s, int rightX, int y, int color, boolean shadow) {
        numLeft(s, rightX - numWidth(s), y, color, shadow);
    }

    public void numLeft(String s, int leftX, int y, int color, boolean shadow) {
        int x = leftX;
        color = a(color);
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            int adv = advance(ch);
            int cw = tr.getWidth(String.valueOf(ch));
            if (Pal.alpha(color) >= 4) c.drawText(tr, String.valueOf(ch), x + (adv - cw) / 2, y, color, shadow);
            x += adv;
        }
    }

    /** Cuts {@code s} to at most {@code maxWidth} pixels, with three dots when something was cut. */
    public String fit(String s, int maxWidth) {
        if (width(s) <= maxWidth) return s;
        String t = s;
        while (t.length() > 1 && width(t + "...") > maxWidth) t = t.substring(0, t.length() - 1);
        int sp = t.lastIndexOf(' '); // cut at a word when that keeps most of the text: "Granja de hierro..." rather than "Granja de hierro (I..."
        if (sp >= 4 && sp >= t.length() / 2) t = t.substring(0, sp);
        return t.stripTrailing() + "...";
    }

    /** Like {@link #fit} for bold text (the bold font is a little wider). */
    public String fitBold(String s, int maxWidth) {
        if (widthBold(s) <= maxWidth) return s;
        String t = s;
        while (t.length() > 1 && widthBold(t + "...") > maxWidth) t = t.substring(0, t.length() - 1);
        int sp = t.lastIndexOf(' ');
        if (sp >= 4 && sp >= t.length() / 2) t = t.substring(0, sp);
        return t.stripTrailing() + "...";
    }

    /**
     * Word-wraps {@code s} into at most {@code maxLines} lines of at most {@code maxWidth} pixels. A text that needs more lines keeps its first lines whole and ends the
     * last one in "..." at a word: a sentence is never cut in the middle of a word or silently.
     */
    public List<String> wrapMax(String s, int maxWidth, int maxLines) {
        List<String> lines = wrap(s, maxWidth);
        if (lines.size() <= maxLines || maxLines < 1) return lines;
        List<String> out = new ArrayList<>(lines.subList(0, maxLines - 1));
        out.add(fit(String.join(" ", lines.subList(maxLines - 1, lines.size())), maxWidth));
        return out;
    }

    /** Word-wraps {@code s} into lines of at most {@code maxWidth} pixels; a newline in the text always starts a new line. */
    public List<String> wrap(String s, int maxWidth) {
        List<String> lines = new ArrayList<>();
        for (String paragraph : s.split("\n", -1)) lines.addAll(wrapOne(paragraph, maxWidth));
        return lines;
    }

    private List<String> wrapOne(String s, int maxWidth) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : s.split(" ")) {
            String trial = line.length() == 0 ? word : line + " " + word;
            if (width(trial) <= maxWidth || line.length() == 0) {
                line.setLength(0);
                line.append(width(trial) > maxWidth ? fit(trial, maxWidth) : trial);
            } else {
                lines.add(line.toString());
                line.setLength(0);
                line.append(width(word) > maxWidth ? fit(word, maxWidth) : word);
            }
        }
        lines.add(line.toString());
        return lines;
    }

    // ---------------------------------------------------------------- items

    private ItemStack stack(Item item) {
        return STACKS.computeIfAbsent(item, ItemStack::new);
    }

    /** A 16 x 16 item icon with its top-left corner at x, y. */
    public void item(Item item, int x, int y) {
        if (alpha < 0.999) c.setShaderColor(1f, 1f, 1f, (float) alpha);
        c.drawItemWithoutEntity(stack(item), x, y);
        if (alpha < 0.999) c.setShaderColor(1f, 1f, 1f, 1f);
    }

    /** A count the way the game draws it on a stack: bottom right of the 16 x 16 icon, above the icon. */
    public void itemCount(String count, int x, int y, int color, boolean shadow) {
        MatrixStack m = c.getMatrices();
        m.push();
        m.translate(0f, 0f, 200f);
        text(count, x + 17 - tr.getWidth(count), y + 9, color, shadow);
        m.pop();
    }
}
