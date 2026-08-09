package com.techviz.exception;

public class OtpResendCooldownException extends RuntimeException {

    public OtpResendCooldownException(long secondsRemaining) {
        super("Please wait " + secondsRemaining + " seconds before requesting another OTP");
    }
}
