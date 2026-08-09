package com.techviz.service.sms;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Logs the OTP instead of sending a real SMS. Swap for a real provider
 * (e.g. MSG91, Twilio) once DLT registration is complete, by providing
 * another SmsSender bean and removing/disabling this one.
 */
@Component
public class LogSmsSender implements SmsSender {

    private static final Logger log = LoggerFactory.getLogger(LogSmsSender.class);

    @Override
    public void sendOtp(String mobileNumber, String otpCode) {
        log.info("OTP for mobile number {}: {}", mobileNumber, otpCode);
    }
}
