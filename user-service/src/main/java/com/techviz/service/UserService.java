package com.techviz.service;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import com.techviz.dto.NewUserRegisterRequest;
import com.techviz.dto.NewUserRegisteredResponse;
import com.techviz.exception.EmailAlreadyExistsException;
import com.techviz.exception.MobileNumberAlreadyExistsException;
import com.techviz.mapper.UserMapper;
import com.techviz.model.User;
import com.techviz.repo.UserRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final OtpService otpService;

    public NewUserRegisteredResponse register(NewUserRegisterRequest request) {
        if (userRepository.existsByEmail(request.getEmail())) {
            throw new EmailAlreadyExistsException(request.getEmail());
        }
        if (userRepository.existsByMobileNumber(request.getMobileNumber())) {
            throw new MobileNumberAlreadyExistsException(request.getMobileNumber());
        }

        User user = User.builder()
                .fullName(request.getFullName())
                .email(request.getEmail())
                .mobileNumber(request.getMobileNumber())
                .password(passwordEncoder.encode(request.getPassword()))
                .build();

        User savedUser = userRepository.save(user);
        otpService.generateAndSendOtp(savedUser);

        return UserMapper.toNewUserRegisteredResponse(savedUser);
    }
}
