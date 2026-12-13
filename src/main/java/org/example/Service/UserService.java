package org.example.Service;

import org.example.bean.requests.AddUserReqParam;
import org.example.common.CommonView;

public interface UserService {
    CommonView createUser(String zone, AddUserReqParam addUserReqParam);
    CommonView getUserById(String zone, String userId);
    CommonView getAllUsers(String zone);
    CommonView updateUser(String zone, String userId, AddUserReqParam addUserReqParam);
    CommonView deleteUser(String zone, String userId);
}
