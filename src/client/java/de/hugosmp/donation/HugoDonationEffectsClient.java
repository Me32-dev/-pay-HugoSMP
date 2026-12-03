package de.hugosmp.donation;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class HugoDonationEffectsClient implements ClientModInitializer {
    private static final String MOD_ID = "hugo_donation_effects";
    private static final long ANIMATION_DURATION_MS = 5_200L;

    // Handles common formats such as $12,345, 12,345$, 12.5k is intentionally
    // not guessed because abbreviated server formats can be ambiguous.
    private static final Pattern MONEY_PATTERN =
            Pattern.compile("(?i)(?:\\$\\s*)?([0-9][0-9,]*(?:\\.\\d{1,2})?)\\s*(?:\\$|usd|coins?|dollars?)?");

    private static volatile long animationStartedAt = 0L;
    private static volatile long lastTriggerAt = 0L;
    private static volatile long currentAmount = 0L;
    private static volatile Tier currentTier = Tier.COMMON;

    @Override
    public void onInitializeClient() {
        // GAME receives server/system messages, including action-bar messages.
        // The overlay flag distinguishes action-bar messages from normal chat.
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            String plain = message.getString();
            detectIncomingPayment(plain);
        });

        HudElementRegistry.addLast(
                Identifier.fromNamespaceAndPath(MOD_ID, "donation_overlay"),
                HugoDonationEffectsClient::renderOverlay
        );
    }

    private static void detectIncomingPayment(String rawMessage) {
        if (rawMessage == null || rawMessage.isBlank()) return;

        String text = rawMessage.toLowerCase(Locale.ROOT);

        // Only trigger on messages that look like money coming IN.
        // Explicitly reject outgoing-payment wording.
        if (containsAny(text, "you paid ", "you sent ", "sent $", "payment sent", "paid to ")) {
            return;
        }

        boolean incoming = containsAny(text,
                "received", "you got", "you earned", "earned", "has paid you",
                "paid you", "deposit", "credited", "sale complete", "item sold",
                "you sold", "sold for", "auction sold", "ah sale", "payout"
        );
        if (!incoming) return;

        long amount = extractAmount(rawMessage);
        if (amount <= 0) return;

        long now = System.currentTimeMillis();

        // Chat and action-bar often repeat the same confirmation. Ignore
        // repeated notifications for a short window to avoid double effects.
        if (now - lastTriggerAt < 1_100L && amount == currentAmount) return;

        currentAmount = amount;
        currentTier = Tier.forAmount(amount);
        animationStartedAt = now;
        lastTriggerAt = now;
    }

    private static boolean containsAny(String text, String... fragments) {
        for (String fragment : fragments) {
            if (text.contains(fragment)) return true;
        }
        return false;
    }

    private static long extractAmount(String message) {
        Matcher matcher = MONEY_PATTERN.matcher(message);
        long best = 0L;

        while (matcher.find()) {
            String number = matcher.group(1).replace(",", "");
            try {
                double parsed = Double.parseDouble(number);
                if (parsed > best && parsed <= Long.MAX_VALUE) {
                    best = (long) parsed;
                }
            } catch (NumberFormatException ignored) {
                // Ignore unrelated numbers in the message.
            }
        }
        return best;
    }

    private static void renderOverlay(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        long started = animationStartedAt;
        if (started == 0L) return;

        long elapsed = System.currentTimeMillis() - started;
        if (elapsed < 0 || elapsed > ANIMATION_DURATION_MS) return;

        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.font == null) return;

        float progress = elapsed / (float) ANIMATION_DURATION_MS;
        float fade = Math.min(1.0f, Math.min(progress * 5.0f, (1.0f - progress) * 4.0f));
        int alpha = Math.max(0, Math.min(255, (int) (fade * 220)));
        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        int centerX = width / 2;
        int centerY = height / 2;

        Tier tier = currentTier;
        int mainColor = (alpha << 24) | (tier.rgb & 0x00FFFFFF);
        int white = (Math.min(255, alpha) << 24) | 0x00FFFFFF;
        int dark = (Math.min(170, alpha) << 24) | 0x00100820;

        // A translucent 2D panel and accent bars: screen-only, no world entities.
        int panelWidth = Math.min(440, width - 24);
        int panelLeft = centerX - panelWidth / 2;
        // Offset above screen center so it does not collide with NoRisk Client crosshair/actionbar HUD modules
        int panelTop = Math.max(12, centerY - 82);
        graphics.fill(panelLeft, panelTop, panelLeft + panelWidth, panelTop + 112, dark);
        graphics.fill(panelLeft, panelTop, panelLeft + panelWidth, panelTop + 3, mainColor);
        graphics.fill(panelLeft, panelTop + 109, panelLeft + panelWidth, panelTop + 112, mainColor);

        // Animated 2D confetti/coin marks. All drawing stays on the HUD.
        int particles = tier.particleCount;
        for (int i = 0; i < particles; i++) {
            double angle = (Math.PI * 2.0 * i / particles) + elapsed * 0.0012;
            double radius = 42 + (i % 5) * 13 + progress * 35;
            int x = centerX + (int) (Math.cos(angle) * radius);
            int y = (panelTop + 56) + (int) (Math.sin(angle) * radius * 0.55);
            int size = 2 + (i % 3);
            int color = (alpha << 24) | (i % 2 == 0 ? 0x00FFD65A : 0x00FFFFFF);
            graphics.fill(x - size, y - size, x + size + 1, y + size + 1, color);
        }

        String tierName = tier.label;
        String amountText = "$" + String.format(Locale.US, "%,d", currentAmount);
        graphics.centeredText(minecraft.font, Component.literal(tierName), centerX, panelTop + 15, mainColor);
        graphics.centeredText(minecraft.font, Component.literal(amountText), centerX, panelTop + 42, white);
        graphics.centeredText(minecraft.font, Component.literal("GELDEINGANG ERKANNT"), centerX, panelTop + 77, white);
    }

    private enum Tier {
        COMMON("COIN RAIN", 0xFFFFD65A, 18),
        EPIC("EPIC", 0xFF55C8FF, 30),
        LEGENDARY("LEGENDARY", 0xFFB36BFF, 44),
        MYTHIC("MYTHIC", 0xFFFF8B45, 58),
        GODLIKE("GODLIKE", 0xFFFFE36E, 76);

        private final String label;
        private final int rgb;
        private final int particleCount;

        Tier(String label, int rgb, int particleCount) {
            this.label = label;
            this.rgb = rgb;
            this.particleCount = particleCount;
        }

        private static Tier forAmount(long amount) {
            if (amount >= 100_000_000L) return GODLIKE;
            if (amount >= 10_000_000L) return MYTHIC;
            if (amount >= 1_000_000L) return LEGENDARY;
            if (amount >= 100_000L) return EPIC;
            return COMMON;
        }
    }
}
