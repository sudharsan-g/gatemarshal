package com.gatemarshal.approval;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import lombok.Builder;
import lombok.Singular;
import lombok.Value;

/**
 * Who may accept drifts in a repo, from {@code .gatemarshal.yml} on the PR's base branch:
 * <pre>
 * reviewers:
 *   - tech-lead-login
 * </pre>
 * GitHub logins, case-insensitive, with or without "@". No file, or no reviewers, means nobody can accept.
 */
@Value
@Builder
public class ReviewerConfig {

    public static final String FILE = ".gatemarshal.yml";

    @Singular
    List<String> reviewers;
    /** Why the file could not be used, or null when it was read (or is simply absent). */
    String problem;

    public static ReviewerConfig none() {
        return ReviewerConfig.builder().build();
    }

    public static ReviewerConfig parse(String yaml) {
        Object root;
        try {
            root = new Yaml(new SafeConstructor(new LoaderOptions())).load(yaml);
        } catch (RuntimeException e) {
            return ReviewerConfig.builder().problem(FILE + " is not valid YAML").build();
        }
        if (root == null) {
            return none();
        }
        if (!(root instanceof Map<?, ?> map)) {
            return ReviewerConfig.builder().problem(FILE + " should be a map with a 'reviewers' list").build();
        }
        Object list = map.get("reviewers");
        if (list == null) {
            return none();
        }
        if (!(list instanceof List<?> items)) {
            return ReviewerConfig.builder().problem("'reviewers' in " + FILE + " should be a list of GitHub logins").build();
        }
        List<String> logins = new ArrayList<>();
        for (Object item : items) {
            String login = item == null ? "" : item.toString().strip();
            if (login.startsWith("@")) {
                login = login.substring(1);
            }
            if (!login.isEmpty()) {
                logins.add(login);
            }
        }
        return ReviewerConfig.builder().reviewers(logins).build();
    }

    public boolean isReviewer(String login) {
        if (login == null) {
            return false;
        }
        String wanted = login.toLowerCase(Locale.ROOT);
        return reviewers.stream().anyMatch(r -> r.toLowerCase(Locale.ROOT).equals(wanted));
    }

    /** "@a, @b" for replies. */
    public String mentions() {
        return String.join(", ", reviewers.stream().map(r -> "@" + r).toList());
    }
}
