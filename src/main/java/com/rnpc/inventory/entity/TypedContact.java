package com.rnpc.inventory.entity;

import com.rnpc.inventory.util.PhoneNumbers;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/**
 * The name, number, email and address a person typed when they placed an order or booked an
 * appointment. Pages show this rather than the customer record, so filing a booking under a record
 * never shows that record's details to whoever made the booking.
 */
@Embeddable
public class TypedContact {

    // A notification holds 500 characters in all, and can carry two names.
    private static final int NOTICE_NAME_LIMIT = 100;

    private String contactName;
    private String contactNumber;
    private String contactEmail;

    @Column(columnDefinition = "TEXT")
    private String contactAddress;

    protected TypedContact() {
    }

    private TypedContact(String name, String number, String email, String address) {
        this.contactName = name;
        this.contactNumber = number;
        this.contactEmail = email;
        this.contactAddress = address;
    }

    /** The copy to store: the number in its usual form, anything left blank as null. */
    public static TypedContact of(String name, String number, String email, String address) {
        return new TypedContact(blankToNull(name), blankToNull(PhoneNumbers.format(number)),
                blankToNull(email), blankToNull(address));
    }

    /**
     * What to show for a booking. A typed copy is used whole, blanks included, so a stored detail
     * never fills a gap in it. The record's own details are used only where there is no copy at all:
     * bookings older than the copy, and ones kept after the customer was removed.
     */
    static TypedContact shown(TypedContact typed, Client client) {
        if (typed != null) {
            return typed;
        }
        if (client == null) {
            return new TypedContact();
        }
        return new TypedContact(client.getFullName(), client.getContactNumber(), client.getEmail(),
                client.getAddress());
    }

    /** The customer record's name when it is not the typed one, else null. For admins only. */
    static String otherRecordName(TypedContact typed, Client client) {
        if (typed == null || typed.contactName == null || client == null || client.getFullName() == null) {
            return null;
        }
        return squash(typed.contactName).equalsIgnoreCase(squash(client.getFullName()))
                ? null : client.getFullName();
    }

    /** How an admin notification names the person: "Juan Cruz (customer record: Nami San)". */
    static String noticeName(TypedContact typed, Client client) {
        String name = shorten(shown(typed, client).contactName);
        String record = otherRecordName(typed, client);
        return record == null ? name : name + " (customer record: " + shorten(record) + ")";
    }

    private static String squash(String value) {
        return value.trim().replaceAll("\\s+", " ");
    }

    private static String shorten(String value) {
        if (value == null) {
            return "A customer";
        }
        return value.length() <= NOTICE_NAME_LIMIT ? value : value.substring(0, NOTICE_NAME_LIMIT) + "...";
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    public String getName() {
        return contactName;
    }

    public String getNumber() {
        return contactNumber;
    }

    public String getEmail() {
        return contactEmail;
    }

    public String getAddress() {
        return contactAddress;
    }
}
