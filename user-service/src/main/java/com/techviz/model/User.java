package com.techviz.model;

import lombok.Getter;
import lombok.Setter;

import java.util.List;

@Getter
@Setter
public class User {

    private String name;
    private String ppId;
    private String email;
    private String password;
    private Enum<Role> role;
    private boolean isActive;
    private boolean isVerified;
    private Address address;
    private String phoneNumber;
    private List<BankAccount> bankAccounts;
}
