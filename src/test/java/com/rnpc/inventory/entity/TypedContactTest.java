package com.rnpc.inventory.entity;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What a booking shows for its person: the typed copy, never topped up from the customer record,
 * and the record's own details only where no copy exists.
 */
class TypedContactTest {

    private static Client record(String name) {
        Client client = new Client();
        client.setFullName(name);
        client.setContactNumber("0999 000 0000");
        client.setEmail("record@example.com");
        client.setAddress("1 Record Street");
        return client;
    }

    private static Order order(TypedContact typed, Client client) {
        Order order = new Order();
        order.setClient(client);
        order.setTypedContact(typed);
        return order;
    }

    @Test
    void theNumberIsStoredInItsUsualFormAndBlanksAsNull() {
        TypedContact typed = TypedContact.of("Juan Cruz", "+639171112222", "  ", "");

        assertEquals("Juan Cruz", typed.getName());
        assertEquals("0917 111 2222", typed.getNumber());
        assertNull(typed.getEmail());
        assertNull(typed.getAddress());
    }

    @Test
    void aTypedCopyIsUsedWholeSoABlankIsNeverFilledFromTheRecord() {
        Order order = order(TypedContact.of("Juan Cruz", "09171112222", "juan@example.com", null),
                record("Nami San"));

        assertEquals("Juan Cruz", order.getContact().getName());
        assertEquals("0917 111 2222", order.getContact().getNumber());
        assertEquals("juan@example.com", order.getContact().getEmail());
        assertNull(order.getContact().getAddress(), "the record's address must not show through");
    }

    @Test
    void withoutACopyTheRecordsDetailsAreShown() {
        Order order = order(null, record("Nami San"));

        assertEquals("Nami San", order.getContact().getName());
        assertEquals("0999 000 0000", order.getContact().getNumber());
        assertEquals("record@example.com", order.getContact().getEmail());
        assertEquals("1 Record Street", order.getContact().getAddress());
        assertNull(order.getRecordNameIfDifferent());
        assertEquals("Nami San", order.getNoticeName());
    }

    @Test
    void theRecordNameIsReportedOnlyWhenItIsADifferentName() {
        Client client = record("Nami San");

        assertNull(order(TypedContact.of(" nami   san ", "09171112222", null, null), client)
                .getRecordNameIfDifferent());

        Order other = order(TypedContact.of("Juan Cruz", "09171112222", null, null), client);
        assertEquals("Nami San", other.getRecordNameIfDifferent());
        assertEquals("Juan Cruz (customer record: Nami San)", other.getNoticeName());
    }

    @Test
    void anAppointmentFollowsTheSameRule() {
        Appointment appointment = new Appointment();
        appointment.setClient(record("Nami San"));
        appointment.setTypedContact(TypedContact.of("Juan Cruz", "09171112222", "juan@example.com", "2 Typed Road"));

        assertEquals("Juan Cruz", appointment.getContact().getName());
        assertEquals("2 Typed Road", appointment.getContact().getAddress());
        assertEquals("Nami San", appointment.getRecordNameIfDifferent());
        assertEquals("Juan Cruz (customer record: Nami San)", appointment.getNoticeName());
    }

    @Test
    void longNamesLeaveRoomInTheFiveHundredCharacterNotification() {
        String name = order(TypedContact.of("a".repeat(255), "09171112222", null, null), record("b".repeat(255)))
                .getNoticeName();

        assertTrue(name.length() < 250, "was " + name.length());
    }
}
