package com.techviz.service.sms;

public interface SmsSender {

    void sendOtp(String mobileNumber, String otpCode);
}
