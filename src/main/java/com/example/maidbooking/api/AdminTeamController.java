package com.example.maidbooking.api;

import com.example.maidbooking.application.AdminTeamService;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.domain.admin.AdminArea;
import com.example.maidbooking.domain.admin.AdminRole;
import com.example.maidbooking.domain.shared.ValidationException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The signed-in admin's own role and what it lets them do ({@code /me}, for every admin), and the Admins page:
 * owners add an admin by mobile number with a role, change a role, or remove an admin.
 */
@RestController
@RequestMapping("/api/v1/admin")
@Access(Access.Level.ADMIN)
public class AdminTeamController {

    public record AddRequest(String mobile, String name, String role) {
    }

    public record RoleRequest(String role) {
    }

    public record TeamResponse(List<AdminTeamService.Member> admins, List<AdminTeamService.RoleOption> roles) {
    }

    private final AdminTeamService team;

    public AdminTeamController(AdminTeamService team) {
        this.team = team;
    }

    /** Who is signed in, their role, and per area of the portal whether they can READ or CHANGE it. */
    @GetMapping("/me")
    public AdminTeamService.Me me(@RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        return team.me(me);
    }

    @Area(AdminArea.ADMINS)
    @GetMapping("/admins")
    public TeamResponse admins(@RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        return new TeamResponse(team.list(me), team.roles());
    }

    /** Body: {"mobile", "name" (optional), "role": OWNER | OPERATIONS | FINANCE | SUPPORT}. 409 ALREADY_ADMIN. */
    @Area(AdminArea.ADMINS)
    @PostMapping("/admins")
    @ResponseStatus(HttpStatus.CREATED)
    public AdminTeamService.Member add(@RequestBody AddRequest request,
                                       @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        return team.add(me, request.mobile(), request.name(), role(request.role()));
    }

    /** Body: {"role"}. 409 LAST_OWNER for the only owner. */
    @Area(AdminArea.ADMINS)
    @PutMapping("/admins/{accountId}/role")
    public AdminTeamService.Member changeRole(@PathVariable String accountId, @RequestBody RoleRequest request,
                                              @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        return team.changeRole(me, accountId, role(request.role()));
    }

    /** Closes the admin's account and signs them out everywhere. 409 REMOVE_SELF or LAST_OWNER. */
    @Area(AdminArea.ADMINS)
    @DeleteMapping("/admins/{accountId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable String accountId,
                       @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        team.remove(me, accountId);
    }

    private static AdminRole role(String value) {
        try {
            return AdminRole.valueOf(value == null ? "" : value.strip().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ValidationException.field("role", "Choose a role: owner, operations, finance or support");
        }
    }
}
