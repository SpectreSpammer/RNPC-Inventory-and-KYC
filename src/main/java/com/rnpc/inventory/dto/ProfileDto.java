package com.rnpc.inventory.dto;

import com.rnpc.inventory.util.PhoneNumbers;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public class ProfileDto {

    @NotEmpty(message = "The name is required!")
    private String fullName;

    @NotEmpty(message = "The address is required!")
    @Size(max = 500, message = "The address cannot exceed 500 characters")
    private String address;

    @NotEmpty(message = "The contact number is required!")
    @Pattern(regexp = PhoneNumbers.PATTERN, message = "Invalid contact number")
    private String contactNumber;

    // No email here, on purpose: it comes from Google sign-in, which finds the account by it, so
    // nothing submitted may change it. The profile page shows it from the account.

    public String getFullName() {
        return fullName;
    }

    public void setFullName(String fullName) {
        this.fullName = fullName;
    }

    public String getAddress() {
        return address;
    }

    public void setAddress(String address) {
        this.address = address;
    }

    public String getContactNumber() {
        return contactNumber;
    }

    public void setContactNumber(String contactNumber) {
        this.contactNumber = contactNumber;
    }
}
