package com.example.maidbooking.application;

import java.util.List;
import java.util.function.Supplier;

/**
 * The Help page's questions and answers, from content (content/help.json), with the support rules' numbers filled
 * in ({reportHours}, {damageCover}, {refundDays}) so the answers can't disagree with what the server does.
 */
public final class HelpService {

    public record Question(String question, String answer) {
    }

    public record Topic(String id, String title, List<Question> questions) {
    }

    public record HelpContent(List<Topic> topics) {
    }

    private final Supplier<HelpContent> content;
    private final SupportPolicy policy;

    public HelpService(Supplier<HelpContent> content, SupportPolicy policy) {
        this.content = content;
        this.policy = policy;
    }

    public HelpContent help() {
        return new HelpContent(content.get().topics().stream()
                .map(t -> new Topic(t.id(), t.title(), t.questions().stream()
                        .map(q -> new Question(fill(q.question()), fill(q.answer())))
                        .toList()))
                .toList());
    }

    private String fill(String text) {
        return text.replace("{reportHours}", String.valueOf(policy.reportHours()))
                .replace("{damageCover}", Labels.rupees(policy.damageCover()))
                .replace("{refundDays}", String.valueOf(policy.refundDays()));
    }
}
