package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class ExternalAutomationTest {

    @Test
    public void generatedTokensHaveHighEntropyAndConstantTimeVerificationRejectsTampering() {
        String tokenA = ExternalAutomationManager.generateRandomToken();
        String tokenB = ExternalAutomationManager.generateRandomToken();
        assertEquals(24, tokenA.length());
        assertNotEquals(tokenA, tokenB);

        assertTrue(ExternalAutomationManager.constantTimeTokenMatches(tokenA, tokenA));
        assertFalse(ExternalAutomationManager.constantTimeTokenMatches(tokenA, tokenB));
        assertFalse(ExternalAutomationManager.constantTimeTokenMatches(tokenA, ""));
        assertFalse(ExternalAutomationManager.constantTimeTokenMatches("short", "short"));
    }

    @Test
    public void validateRequestEnforcesFeatureSwitchTokenBrandCooldownAndActionId() {
        String secret = ExternalAutomationManager.generateRandomToken();
        ExternalAutomationManager.TriggerRequest validClimate =
                new ExternalAutomationManager.TriggerRequest("climate", "ZEEKR", secret, true);

        // 1. Feature disabled -> blocked even with valid token
        ExternalAutomationManager.ValidationResult disabled = ExternalAutomationManager.validateRequest(
                false, secret, "ZEEKR", validClimate, -1L, 10_000L);
        assertFalse(disabled.allowed());
        assertEquals(ExternalAutomationManager.ValidationVerdict.DISABLED, disabled.verdict());

        // 2. Wrong token -> blocked
        ExternalAutomationManager.ValidationResult badToken = ExternalAutomationManager.validateRequest(
                true, secret, "ZEEKR",
                new ExternalAutomationManager.TriggerRequest("climate", "ZEEKR", "wrong_token_1234567890", true),
                -1L, 10_000L);
        assertFalse(badToken.allowed());
        assertEquals(ExternalAutomationManager.ValidationVerdict.INVALID_TOKEN, badToken.verdict());

        // 3. Brand mismatch -> prevents Car A's NFC sticker from triggering Car B
        ExternalAutomationManager.ValidationResult wrongBrand = ExternalAutomationManager.validateRequest(
                true, secret, "GALAXY", validClimate, -1L, 10_000L);
        assertFalse(wrongBrand.allowed());
        assertEquals(ExternalAutomationManager.ValidationVerdict.BRAND_MISMATCH, wrongBrand.verdict());

        // 4. Duplicate NFC tap within 1500ms -> rate-limited
        ExternalAutomationManager.ValidationResult duplicateTap = ExternalAutomationManager.validateRequest(
                true, secret, "ZEEKR", validClimate, 10_000L, 10_800L);
        assertFalse(duplicateTap.allowed());
        assertEquals(ExternalAutomationManager.ValidationVerdict.RATE_LIMITED, duplicateTap.verdict());

        // 5. Valid car action -> allowed
        ExternalAutomationManager.ValidationResult allowed = ExternalAutomationManager.validateRequest(
                true, secret, "ZEEKR", validClimate, 10_000L, 12_000L);
        assertTrue(allowed.allowed());
        assertEquals(CarAction.CLIMATE, allowed.carAction());
        assertFalse(allowed.refreshOnly());

        // 6. Refresh action -> allowed & marked refreshOnly
        ExternalAutomationManager.ValidationResult refresh = ExternalAutomationManager.validateRequest(
                true, secret, "ZEEKR",
                new ExternalAutomationManager.TriggerRequest("refresh", "", secret, false),
                -1L, 20_000L);
        assertTrue(refresh.allowed());
        assertNull(refresh.carAction());
        assertTrue(refresh.refreshOnly());
    }

    @Test
    public void confirmationPolicyRespectsPerActionSettingsAndForceConfirmOverride() {
        ConfirmationCoordinator.Settings seamless = new ConfirmationCoordinator.Settings(false, false);
        ConfirmationCoordinator.Settings wearableConfirmOn = new ConfirmationCoordinator.Settings(true, false);
        ConfirmationCoordinator.Settings voiceConfirmOn = new ConfirmationCoordinator.Settings(false, true);

        // Refresh never requires control confirmation dialog
        assertFalse(ExternalAutomationManager.requiresInteractiveConfirmation(true, wearableConfirmOn, true));

        // Seamless action (user turned off both confirmations) dispatches directly unless forceConfirmAll is enabled
        assertFalse(ExternalAutomationManager.requiresInteractiveConfirmation(false, seamless, false));
        assertTrue(ExternalAutomationManager.requiresInteractiveConfirmation(true, seamless, false));

        // Any action with secondary confirmation still enabled prompts confirmation dialog
        assertTrue(ExternalAutomationManager.requiresInteractiveConfirmation(false, wearableConfirmOn, false));
        assertTrue(ExternalAutomationManager.requiresInteractiveConfirmation(false, voiceConfirmOn, false));
    }

    @Test
    public void buildTriggerUriStringIncludesSchemeActionBrandAndToken() {
        String uri = ExternalAutomationManager.buildTriggerUriString("window_vent", "GALAXY", "tok_1234567890abcdef");
        assertEquals("otrong://carcontrol/trigger?action=window_vent&brand=GALAXY&token=tok_1234567890abcdef", uri);
    }
}
