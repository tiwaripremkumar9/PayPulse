package com.techviz.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

@Data
public class UserLoginRequest {

    @NotBlank(message = "Mobile number is required")
    @Pattern(regexp = "^[6-9]\\d{9}$", message = "Enter a valid 10-digit Indian mobile number")
    private String mobileNumber;

    @NotBlank(message = "Password is required")
    private String password;

    // Device fingerprint — passed to Fraud Detection on every login.
    @NotBlank(message = "Device ID is required")
    private String deviceId;
}
