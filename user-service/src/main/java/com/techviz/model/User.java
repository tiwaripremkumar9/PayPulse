package com.techviz.model;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
/*
 * @Builder: Generates a builder pattern for object creation. Provides a fluent API to construct
 * objects step-by-step with method chaining instead of constructors.
 * Example: UserEntity user = UserEntity.builder()
 *              .email("john@example.com")
 *              .password("secret123")
 *              .build();
 */
@Builder
@Entity
@Table(
        name = "users",
        uniqueConstraints = {
                @UniqueConstraint( columnNames = "email"),
                @UniqueConstraint(columnNames = "mobile_number")
        }
)
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "paypulse_id", nullable = false, updatable = false)
    private UUID payPulseId;

    @Column(name = "full_name", nullable = false)
    private String fullName;

    @Column(name = "email", nullable = false, unique = true)
    private String email;

    @Column(name = "password", nullable = false)
    private String password;

    @Column(name = "mobile_number", nullable = false, unique = true)
    private String mobileNumber;

     @Enumerated(EnumType.STRING)
    @Column(name = "account_status", nullable = false)
    /*
     * @Builder.Default: Sets a default value for a field when using builder pattern.
     * If not explicitly set during object creation, uses the default value instead of null.
     * Example: UserEntity user = UserEntity.builder()
     *              .email("john@example.com")
     *              .build();  // accountStatus automatically = PENDING_VERIFICATION
     */
    @Builder.Default
    private AccountStatus accountStatus =  AccountStatus.PENDING_VERIFICATION;

    @Enumerated(EnumType.STRING)
    @Column(name = "kyc_status", nullable = false)
    @Builder.Default
    private KYCStatus kycStatus = KYCStatus.PENDING;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "user_roles", joinColumns = @JoinColumn(name = "user_id"))
    @Column(name = "role")
    @Enumerated(EnumType.STRING)
    @Builder.Default
    private Set<Role> roles = new HashSet<>();

    /* OTP related fields */
    @Column(name = "otp", nullable = true)
    private String otp;
    @Column(name = "otp_expires_at", nullable = true)
    private LocalDateTime otpExpiresAt;
    @Column(name = "otp_attempts", nullable = false)
    @Builder.Default
    private int otpAttempts = 0;

    /* Audit related fields */
    // Automatically sets the timestamp when entity is first created
    @CreationTimestamp
    @Column(name = "user_create_tsp", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    // Automatically updates the timestamp whenever entity is modified
    @UpdateTimestamp
    @Column(name = "user_update_tsp", nullable = false)
    private LocalDateTime updatedAt;

    @Column(name = "last_login_at", nullable = true)
    private LocalDateTime lastLoginAt;

    /* Security related fields */
    @Column(name = "failed_login_attempts", nullable = false)
    @Builder.Default
    private int failedLoginAttempts = 0;

    @Column(name = "locked_until")
    private LocalDateTime lockedUntil;

}
