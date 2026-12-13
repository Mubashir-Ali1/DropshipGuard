package org.example.bean.requests;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class AddUserReqParam {
    private String name;
    private String email;
    private String password;
    private String role;
    private String contactNumber;
}
