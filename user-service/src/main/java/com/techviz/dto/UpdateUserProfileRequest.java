package com.techviz.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;

public class UpdateUserProfileRequest {

    // Optional — only update if provided
    @Size(min = 2, max = 100, message = "Full name must be between 2 and 100 characters")
    private String fullName;

    // Changing email requires OTP re-verification before saving
    @Email(message = "Enter a valid email address")
    private String email;

    //mobileNumber is intentionally NOT here — it cannot be changed after registration
}
