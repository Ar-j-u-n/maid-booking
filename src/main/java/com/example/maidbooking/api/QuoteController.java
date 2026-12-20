package com.example.maidbooking.api;

import com.example.maidbooking.api.dto.QuoteRequest;
import com.example.maidbooking.api.dto.QuoteResponse;
import com.example.maidbooking.application.QuoteService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Prices a visit under the rules in force. Public, like search: nothing is held or saved. */
@RestController
@RequestMapping("/api/v1/quotes")
@Access(Access.Level.PUBLIC)
public class QuoteController {

    private final QuoteService quotes;

    public QuoteController(QuoteService quotes) {
        this.quotes = quotes;
    }

    @PostMapping
    public QuoteResponse quote(@Valid @RequestBody QuoteRequest request) {
        return QuoteResponse.from(quotes.quote(request.maidId(), request.service(), request.start().toInstant(),
                request.durationMinutes(), request.tip()));
    }
}
