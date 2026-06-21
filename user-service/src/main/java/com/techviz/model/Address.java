package com.techviz.model;

import jakarta.persistence.Entity;
import lombok.Getter;
import lombok.Setter;

@Entity
@Getter
@Setter
public class Address {

    private String houseOrFlat;
    private String street;
    private String city;
    private String state;
    private String zip;
    private String country;
    private String landmark;
    private User user;

}
