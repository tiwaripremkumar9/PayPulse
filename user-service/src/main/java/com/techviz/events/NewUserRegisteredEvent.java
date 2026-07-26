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
public class NewUserRegisteredEvent {

    // Every Kafka event carries a unique eventId for deduplication at the consumer side
    private UUID eventId;

    private UUID userId;
    private String fullName;
    private String mobileNumber;
    private String email;
    private LocalDateTime registeredAt;

    // Kafka topic this event is published to: "user.registered"
    // Wallet Service consumes this to auto-create a wallet for the new user
    // Notification Service consumes this to send a welcome message
}
