package com.techviz.model;

public enum KYCStatus {
    NOT_SUBMITTED,  // User has not submitted KYC documents yet
    PENDING,        // Documents submitted, under review
    VERIFIED,       // KYC approved — full transaction limits unlocked
    REJECTED        // KYC rejected — user must resubmit
}
