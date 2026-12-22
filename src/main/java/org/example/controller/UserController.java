package org.example.controller;

import org.example.config.access.Access;
import org.example.config.access.Access.Rule;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.example.Service.UserService;
import org.example.Util.URIs;
import org.example.bean.requests.AddUserReqParam;
import org.example.common.CommonView;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** User CRUD (owner only, see AuthInterceptor; passwords are hashed). Prefer /auth/users, which the Team page uses. */
@RestController
@CrossOrigin(origins = "*")
@RequiredArgsConstructor
@Access(Rule.OWNER)
public class UserController {

    private final UserService userService;

    @Operation(summary = "Create user", description = "Register a new user")
    @PostMapping(value = URIs.BASE + URIs.USER + URIs.CREATE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> createUser(
            @RequestHeader String zone,
            @RequestBody AddUserReqParam addUserReqParam) {
        return new ResponseEntity<>(userService.createUser(zone, addUserReqParam), HttpStatus.OK);
    }

    @Operation(summary = "Get user by ID", description = "Fetch a single user by their ID")
    @GetMapping(value = URIs.BASE + URIs.USER + URIs.GET_BY_ID, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> getUserById(
            @RequestHeader String zone,
            @RequestParam String userId) {
        return new ResponseEntity<>(userService.getUserById(zone, userId), HttpStatus.OK);
    }

    @Operation(summary = "Get all users", description = "Fetch all registered users")
    @GetMapping(value = URIs.BASE + URIs.USER + URIs.GET_ALL, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> getAllUsers(@RequestHeader String zone) {
        return new ResponseEntity<>(userService.getAllUsers(zone), HttpStatus.OK);
    }

    @Operation(summary = "Update user", description = "Update an existing user's details")
    @PutMapping(value = URIs.BASE + URIs.USER + URIs.UPDATE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> updateUser(
            @RequestHeader String zone,
            @RequestParam String userId,
            @RequestBody AddUserReqParam addUserReqParam) {
        return new ResponseEntity<>(userService.updateUser(zone, userId, addUserReqParam), HttpStatus.OK);
    }

    @Operation(summary = "Delete user", description = "Delete a user by their ID")
    @DeleteMapping(value = URIs.BASE + URIs.USER + URIs.DELETE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> deleteUser(
            @RequestHeader String zone,
            @RequestParam String userId) {
        return new ResponseEntity<>(userService.deleteUser(zone, userId), HttpStatus.OK);
    }
}
