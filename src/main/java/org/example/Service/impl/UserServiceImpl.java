package org.example.Service.impl;

import lombok.RequiredArgsConstructor;
import org.example.Service.UserService;
import org.example.bean.requests.AddUserReqParam;
import org.example.Service.auth.PasswordHasher;
import org.example.Service.preferences.PreferencesService;
import org.example.Service.today.AddOrderDraftService;
import org.example.common.CommonView;
import org.example.entity.Users;
import org.example.repository.UserRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class UserServiceImpl implements UserService {

    private final UserRepository userRepository;
    private final PreferencesService preferencesService;
    private final AddOrderDraftService addOrderDraftService;

    @Override
    public CommonView createUser(String zone, AddUserReqParam req) {
        if (userRepository.existsByEmail(req.getEmail())) {
            return new CommonView(409, "User with this email already exists");
        }

        Users user = new Users();
        user.setName(req.getName());
        user.setEmail(req.getEmail() == null ? null : req.getEmail().trim().toLowerCase());
        // Never stored in plain text.
        if (req.getPassword() != null && !req.getPassword().isBlank()) {
            user.setPasswordHash(PasswordHasher.hash(req.getPassword()));
            user.setMustChangePassword(true);
        }
        user.setRole(req.getRole());
        user.setContactNumber(req.getContactNumber());
        user.setActive(true);
        user.setDateTime(LocalDateTime.now());

        Users saved = userRepository.save(user);
        return new CommonView(200, "User created successfully", saved);
    }

    @Override
    public CommonView getUserById(String zone, String userId) {
        Optional<Users> user = userRepository.findById(userId);
        if (user.isEmpty()) {
            return new CommonView(404, "User not found");
        }
        return new CommonView(200, "User fetched successfully", user.get());
    }

    @Override
    public CommonView getAllUsers(String zone) {
        List<Users> users = userRepository.findAll();
        return new CommonView(200, "Users fetched successfully", users);
    }

    @Override
    public CommonView updateUser(String zone, String userId, AddUserReqParam req) {
        Optional<Users> existing = userRepository.findById(userId);
        if (existing.isEmpty()) {
            return new CommonView(404, "User not found");
        }

        Users user = existing.get();
        user.setName(req.getName());
        user.setEmail(req.getEmail() == null ? null : req.getEmail().trim().toLowerCase());
        if (req.getPassword() != null && !req.getPassword().isBlank()) {
            user.setPasswordHash(PasswordHasher.hash(req.getPassword()));
        }
        user.setPassword(null);
        user.setRole(req.getRole());
        user.setContactNumber(req.getContactNumber());

        Users updated = userRepository.save(user);
        return new CommonView(200, "User updated successfully", updated);
    }

    @Override
    public CommonView deleteUser(String zone, String userId) {
        if (!userRepository.existsById(userId)) {
            return new CommonView(404, "User not found");
        }
        userRepository.deleteById(userId);
        preferencesService.deleteForUser(userId);
        addOrderDraftService.deleteForUser(userId);
        return new CommonView(200, "User deleted successfully");
    }
}
