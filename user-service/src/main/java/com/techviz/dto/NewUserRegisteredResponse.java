package com.techviz.dto;

import com.techviz.model.AccountStatus;
import com.techviz.model.KYCStatus;
import com.techviz.model.Role;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Set;
import java.util.UUID;

@Data
public class NewUserRegisteredResponse {


    private UUID id;
    private String fullName;
    private String mobileNumber;
    private String email;
    private AccountStatus accountStatus;
    private KYCStatus kycStatus;
    private Set<Role> roles;
    private LocalDateTime createdAt;
    private LocalDateTime lastLoginAt;

    // - password (never exposed)
    // - otpCode (internal only)
    // - failedLoginAttempts (internal only)
    // - version (Hibernate internal)
    // - lockedUntil (internal only)
}
