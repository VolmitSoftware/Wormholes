package art.arcane.wormholes.access;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

class PortalRoleTest {
    @Test
    void storedRoleNamesReadBackWhateverTheirCaseAndPadding() {
        assertSame(PortalRole.CO_OWNER, PortalRole.fromName("CO_OWNER"));
        assertSame(PortalRole.USER, PortalRole.fromName(" user "));
        assertSame(PortalRole.DENIED, PortalRole.fromName("Denied"));
    }

    @Test
    void anythingThatIsNotARoleNameReadsAsNoRole() {
        assertNull(PortalRole.fromName(null));
        assertNull(PortalRole.fromName(""));
        assertNull(PortalRole.fromName("   "));
        assertNull(PortalRole.fromName("null"));
        assertNull(PortalRole.fromName("ADMIN"));
    }
}
