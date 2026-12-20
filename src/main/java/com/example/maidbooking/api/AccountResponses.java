package com.example.maidbooking.api;

import com.example.maidbooking.api.dto.AccountResponse;
import com.example.maidbooking.api.dto.MaidResponse;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.domain.account.Account;
import org.springframework.stereotype.Component;

@Component
public class AccountResponses {

    private final MaidRepository maids;

    public AccountResponses(MaidRepository maids) {
        this.maids = maids;
    }

    public AccountResponse of(Account account) {
        MaidResponse professional = account.maidId() == null ? null
                : maids.findById(account.maidId()).map(MaidResponse::forOwner).orElse(null);
        return new AccountResponse(account.id(), account.role(), account.mobile(), account.name(), account.email(),
                account.status(), account.createdAt(), professional);
    }
}
