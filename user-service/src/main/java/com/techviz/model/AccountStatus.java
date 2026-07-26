package com.techviz.model;

public enum AccountStatus {

    PENDING_VERIFICATION,   // Registered but OTP not yet verified
    ACTIVE,                 // Fully functional account
    LOCKED,                 // Temporarily locked due to failed login attempts
    SUSPENDED,              // Suspended by system due to fraud detection
    CLOSED                  // User has requested account closure
}

