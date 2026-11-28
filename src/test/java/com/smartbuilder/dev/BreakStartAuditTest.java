package com.smartbuilder.dev;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BreakStartAuditTest {
    @Test void aLaterLegalStartDoesNotEraseAnEarlierOffTargetStart() {
        var audit = new BreakStartAudit.State();
        audit.observe(true, "legal first target");
        assertNull(audit.failure());
        audit.observe(false, "off target at 4,5,6");
        audit.observe(true, "legal later target");
        assertEquals("off target at 4,5,6", audit.failure());
    }
}
