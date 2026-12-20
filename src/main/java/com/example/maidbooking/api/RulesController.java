package com.example.maidbooking.api;

import com.example.maidbooking.domain.admin.AdminArea;
import com.example.maidbooking.api.dto.RulesDraft;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.application.RuleBook;
import com.example.maidbooking.domain.rules.RuleSet;
import com.example.maidbooking.domain.shared.UnauthorizedException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The business rules: the version in force (public, so the apps can show durations, tips and the refund
 * policy), and for admins every version and publishing a new one.
 */
@RestController
@Area(AdminArea.RULES)
@Access(Access.Level.ADMIN)
public class RulesController {

    private final RuleBook rules;

    public RulesController(RuleBook rules) {
        this.rules = rules;
    }

    @Access(Access.Level.PUBLIC)
    @GetMapping("/api/v1/rules/current")
    public RuleSet current() {
        return rules.current();
    }

    /** Newest first, including versions that take effect later. */
    @GetMapping("/api/v1/admin/rules")
    public List<RuleSet> history() {
        return rules.history();
    }

    @GetMapping("/api/v1/admin/rules/{version}")
    public RuleSet version(@PathVariable int version) {
        return rules.version(version);
    }

    @PostMapping("/api/v1/admin/rules")
    @ResponseStatus(HttpStatus.CREATED)
    public RuleSet publish(@RequestBody RulesDraft draft,
                           @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        if (me == null) {
            throw new UnauthorizedException(
                    "Sign in as an admin to publish rules", "SIGN_IN_REQUIRED");
        }
        return rules.publish(me, draft.toDraft());
    }
}
