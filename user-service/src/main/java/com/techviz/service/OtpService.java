package com.techviz.service;

import java.security.SecureRandom;
import java.time.LocalDateTime;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.techviz.exception.InvalidOtpException;
import com.techviz.exception.OtpResendCooldownException;
import com.techviz.exception.UserNotFoundException;
import com.techviz.model.AccountStatus;
import com.techviz.model.User;
import com.techviz.repo.UserRepository;
import com.techviz.service.sms.SmsSender;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class OtpService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserRepository userRepository;
    private final SmsSender smsSender;

    @Value("${otp.expiry-minutes}")
    private long expiryMinutes;

    @Value("${otp.max-attempts}")
    private int maxAttempts;

    @Value("${otp.resend-cooldown-seconds}")
    private long resendCooldownSeconds;

    public void generateAndSendOtp(User user) {
        String otpCode = String.format("%06d", RANDOM.nextInt(1_000_000));

        user.setOtp(otpCode);
        user.setOtpExpiresAt(LocalDateTime.now().plusMinutes(expiryMinutes));
        user.setOtpAttempts(0);
        userRepository.save(user);

        smsSender.sendOtp(user.getMobileNumber(), otpCode);
    }

    public void resendOtp(String mobileNumber) {
        User user = userRepository.findByMobileNumber(mobileNumber)
                .orElseThrow(() -> new UserNotFoundException(mobileNumber));

        LocalDateTime lastSentAt = user.getOtpExpiresAt() == null
                ? null
                : user.getOtpExpiresAt().minusMinutes(expiryMinutes);
        if (lastSentAt != null) {
            LocalDateTime cooldownEndsAt = lastSentAt.plusSeconds(resendCooldownSeconds);
            if (LocalDateTime.now().isBefore(cooldownEndsAt)) {
                long secondsRemaining = java.time.Duration.between(LocalDateTime.now(), cooldownEndsAt).getSeconds();
                throw new OtpResendCooldownException(secondsRemaining);
            }
        }

        generateAndSendOtp(user);
    }

    public void verifyOtp(String mobileNumber, String otpCode) {
        User user = userRepository.findByMobileNumber(mobileNumber)
                .orElseThrow(() -> new UserNotFoundException(mobileNumber));

        if (user.getAccountStatus() == AccountStatus.ACTIVE) {
            throw new InvalidOtpException("Mobile number is already verified");
        }

        if (user.getOtp() == null || user.getOtpExpiresAt() == null
                || LocalDateTime.now().isAfter(user.getOtpExpiresAt())) {
            throw new InvalidOtpException("OTP has expired. Please request a new one");
        }

        if (user.getOtpAttempts() >= maxAttempts) {
            throw new InvalidOtpException("Maximum OTP attempts exceeded. Please request a new one");
        }

        if (!user.getOtp().equals(otpCode)) {
            user.setOtpAttempts(user.getOtpAttempts() + 1);
            userRepository.save(user);
            throw new InvalidOtpException("Incorrect OTP");
        }

        user.setAccountStatus(AccountStatus.ACTIVE);
        user.setOtp(null);
        user.setOtpExpiresAt(null);
        user.setOtpAttempts(0);
        userRepository.save(user);
    }
}
