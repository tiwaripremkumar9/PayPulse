package com.techviz.events;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserSuspendedEvent {

    private UUID eventId;

    private UUID userId;
    private String mobileNumber;

    // Why the account was suspended — stored for compliance
    private String reason;

    private LocalDateTime suspendedAt;

    // Kafka topic: "user.suspended"
    // Notification Service consumes this to immediately alert the account owner
    // Payment Service consumes this to block any in-flight payments from this user
}
