package com.techviz.mapper;

import com.techviz.dto.NewUserRegisteredResponse;
import com.techviz.model.User;

public final class UserMapper {

    private UserMapper() {
    }

    public static NewUserRegisteredResponse toNewUserRegisteredResponse(User user) {
        NewUserRegisteredResponse response = new NewUserRegisteredResponse();
        response.setId(user.getPayPulseId());
        response.setFullName(user.getFullName());
        response.setMobileNumber(user.getMobileNumber());
        response.setEmail(user.getEmail());
        response.setAccountStatus(user.getAccountStatus());
        response.setKycStatus(user.getKycStatus());
        response.setRoles(user.getRoles());
        response.setCreatedAt(user.getCreatedAt());
        response.setLastLoginAt(user.getLastLoginAt());
        return response;
    }
}
