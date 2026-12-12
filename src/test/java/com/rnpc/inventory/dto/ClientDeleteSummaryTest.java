package com.rnpc.inventory.dto;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The confirmation sentence for removing a customer (customers batch D1). Pure Java. */
class ClientDeleteSummaryTest {

    @Test
    void aClientWithSalesIsArchivedAndTheTextSaysWhatIsDeletedAndKept() {
        // deletes 3 job orders and 2 orders; keeps 5 job orders and 3 orders; linked account
        ClientDeleteSummary s = new ClientDeleteSummary("nami san", true, 5, 3, 0, 3, 2, 0);

        assertTrue(s.isArchive());
        assertEquals("This deletes 3 job orders and 2 orders. 5 job orders and 3 orders are sales and will be kept"
                + " under the name nami san. Their contact details and photo ID will be removed."
                + " Their sign-in account stays, and they can still see their past purchases.", s.getMessage());
    }

    @Test
    void whenNothingIsDeletedTheArchiveTextStartsWithTheKeptSales() {
        ClientDeleteSummary s = new ClientDeleteSummary("nami san", false, 1, 0, 0, 0, 0, 0);

        assertEquals("1 job order is a sale and will be kept under the name nami san."
                + " Their contact details and photo ID will be removed.", s.getMessage());
    }

    @Test
    void aClientWithoutSalesIsDeletedWithItsJobOrders() {
        ClientDeleteSummary s = new ClientDeleteSummary("nami san", false, 0, 0, 0, 2, 0, 0);

        assertFalse(s.isArchive());
        assertEquals("This deletes the customer and 2 job orders.", s.getMessage());
    }

    @Test
    void aClientWithNothingAtAllIsJustDeleted() {
        assertEquals("This deletes the customer.", new ClientDeleteSummary("x", false, 0, 0, 0, 0, 0, 0).getMessage());
    }

    @Test
    void aLinkedAccountWithNoSalesOnlySaysTheAccountStays() {
        ClientDeleteSummary s = new ClientDeleteSummary("nami san", true, 0, 0, 0, 1, 1, 1);

        assertEquals("This deletes the customer and 1 job order, 1 order and 1 appointment."
                + " Their sign-in account stays.", s.getMessage());
        assertFalse(s.getMessage().contains("past purchases"));
    }

    @Test
    void aBlankNameReadsAsThisCustomer() {
        assertTrue(new ClientDeleteSummary("  ", false, 1, 0, 0, 0, 0, 0).getMessage()
                .contains("under the name this customer"));
    }
}
