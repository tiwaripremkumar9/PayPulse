package com.techviz.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.techviz.dto.NewUserRegisterRequest;
import com.techviz.dto.NewUserRegisteredResponse;
import com.techviz.dto.OtpResendRequest;
import com.techviz.dto.OtpVerifyRequest;
import com.techviz.service.OtpService;
import com.techviz.service.UserService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/v1/users")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;
    private final OtpService otpService;

    @PostMapping("/register")
    public ResponseEntity<NewUserRegisteredResponse> register(@Valid @RequestBody NewUserRegisterRequest request) {
        NewUserRegisteredResponse response = userService.register(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping("/verify-otp")
    public ResponseEntity<Void> verifyOtp(@Valid @RequestBody OtpVerifyRequest request) {
        otpService.verifyOtp(request.getMobileNumber(), request.getOtpCode());
        return ResponseEntity.ok().build();
    }

    @PostMapping("/resend-otp")
    public ResponseEntity<Void> resendOtp(@Valid @RequestBody OtpResendRequest request) {
        otpService.resendOtp(request.getMobileNumber());
        return ResponseEntity.ok().build();
    }
}
