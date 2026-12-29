package livehider.text;

import livehider.LiveHiderConfig;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PrivacyExemptionsTest {
    private LiveHiderConfig previousConfig;

    @BeforeEach void setUp() throws Exception {
        previousConfig = LiveHiderConfig.get();
        LiveHiderConfig cfg = new LiveHiderConfig();
        cfg.anonymizeNames = true;
        cfg.anonymizeSelfName = false;
        cfg.nameTemplate = "[Player]#";
        cfg.nameDigits = 4;
        setConfig(cfg);
        PrivacyExemptions.setExempt(List.of());
        NameAnonymizer.resetSession();
    }

    @AfterEach void tearDown() throws Exception {
        PrivacyExemptions.setExempt(List.of());
        setConfig(previousConfig);
    }

    private static void setConfig(LiveHiderConfig cfg) throws Exception {
        Field f = LiveHiderConfig.class.getDeclaredField("INSTANCE");
        f.setAccessible(true);
        f.set(null, cfg);
    }

    @Test void exemptUuidsKeepRealNamesWhileStrangersStayAnonymized() {
        UUID partyId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID strangerId = UUID.fromString("22222222-2222-2222-2222-222222222222");

        NameAnonymizer.register("PartyMate", partyId);
        NameAnonymizer.register("StrangerBob", strangerId);

        // Before exemption: both anonymized.
        String before = NameAnonymizer.applyToText("PartyMate met StrangerBob");
        assertFalse(before.contains("PartyMate"));
        assertFalse(before.contains("StrangerBob"));

        // Exempt party member: immediately restores real name across text & display-name path.
        PrivacyExemptions.setExempt(List.of(partyId));
        assertTrue(PrivacyExemptions.isExempt(partyId));
        assertFalse(PrivacyExemptions.isExempt(strangerId));

        String after = NameAnonymizer.applyToText("PartyMate met StrangerBob");
        assertTrue(after.contains("PartyMate"), "Exempt player must stay visible in chat/text: " + after);
        assertFalse(after.contains("StrangerBob"), "Non-exempt player must stay anonymized: " + after);

        Component partyTag = Component.literal("PartyMate");
        Component strangerTag = Component.literal("StrangerBob");
        assertSame(partyTag, NameAnonymizer.applyPlayerDisplayName(partyTag, partyId, false));
        assertNotEquals("StrangerBob",
            NameAnonymizer.applyPlayerDisplayName(strangerTag, strangerId, false).getString());

        // Clearing exemption immediately re-anonymizes PartyMate without reconnect.
        PrivacyExemptions.setExempt(List.of());
        assertFalse(PrivacyExemptions.isExempt(partyId));
        String restored = NameAnonymizer.applyToText("PartyMate met StrangerBob");
        assertFalse(restored.contains("PartyMate"));
        assertFalse(restored.contains("StrangerBob"));
    }
}
