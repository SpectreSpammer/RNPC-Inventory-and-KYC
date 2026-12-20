package com.rnpc.inventory.entity;

import jakarta.persistence.*;

import java.util.Date;

@Entity
@Table(name = "rnpc_clients")
public class Client {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long clientId;

    private String fullName;
    private String contactNumber;
    private String email;

    @Column(columnDefinition = "TEXT")
    private String address;

    private Date createdAt;
    private String imageFileName;

    // Set when the customer was removed but had sales to keep (customers batch D1): the row stays so
    // those orders, repairs and appointments keep their name, and the contact details, address and
    // photo are cleared. Null for every active client. See ClientService.removeClient.
    private Date archivedAt;

    // The sign-in account this record belongs to - it's how a customer's own orders, appointments
    // and repair history get scoped to them. Set only when the record is created for that account
    // (ClientService.clientForBooking), never on a record that already existed. Null for walk-ins
    // and signed-out bookings.
    @ManyToOne
    @JoinColumn(name = "user_id")
    private User user;

    // The latest of: when and how this record was created (booking, checkout, walk-in ticket or the
    // Customers page), or staff linking or unlinking it by hand. Unlinked records carry both too.
    // Null only on records made before these existed and not linked or unlinked since.
    private Date linkedAt;
    private String linkedBy;

    public Long getClientId() {
        return clientId;
    }

    public void setClientId(Long clientId) {
        this.clientId = clientId;
    }

    public String getFullName() {
        return fullName;
    }

    public void setFullName(String fullName) {
        this.fullName = fullName;
    }

    public String getContactNumber() {
        return contactNumber;
    }

    public void setContactNumber(String contactNumber) {
        this.contactNumber = contactNumber;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getAddress() {
        return address;
    }

    public void setAddress(String address) {
        this.address = address;
    }

    public Date getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Date createdAt) {
        this.createdAt = createdAt;
    }

    public String getImageFileName() {
        return imageFileName;
    }

    public void setImageFileName(String imageFileName) {
        this.imageFileName = imageFileName;
    }

    public Date getArchivedAt() {
        return archivedAt;
    }

    public void setArchivedAt(Date archivedAt) {
        this.archivedAt = archivedAt;
    }

    public boolean isArchived() {
        return archivedAt != null;
    }

    public User getUser() {
        return user;
    }

    public void setUser(User user) {
        this.user = user;
    }

    public Date getLinkedAt() {
        return linkedAt;
    }

    public void setLinkedAt(Date linkedAt) {
        this.linkedAt = linkedAt;
    }

    public String getLinkedBy() {
        return linkedBy;
    }

    public void setLinkedBy(String linkedBy) {
        this.linkedBy = linkedBy;
    }
}
