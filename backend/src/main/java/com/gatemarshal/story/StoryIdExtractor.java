package com.gatemarshal.story;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.gatemarshal.github.dto.PullRequestEventDto;

/**
 * Finds the story key (e.g. PAY-118) a pull request is for. Looks in the title first, then the
 * branch name, then the description, and uses the first place that has one.
 */
@Component
public class StoryIdExtractor {

    /**
     * Upper-case project key, a dash, a number, and an optional lower-case letter for split
     * stories (REF-201a). It must not touch other letters or digits on either side.
     */
    private static final Pattern KEY = Pattern.compile("(?<![A-Za-z0-9])([A-Z][A-Z0-9]{1,9})-(\\d{1,6})([a-z])?(?![A-Za-z0-9])");

    /** Branch names are usually lower case ("story/pay-118-retry-limit"). */
    private static final Pattern BRANCH_KEY = Pattern.compile("(?<![A-Za-z0-9])([A-Za-z][A-Za-z0-9]{1,9})-(\\d{1,6})([a-z])?(?![A-Za-z0-9])");

    /** Code blocks, inline code and HTML comments in a description often hold things like SHA-256. */
    private static final Pattern IGNORED_IN_DESCRIPTION = Pattern.compile("(?s)```.*?```|`[^`\\n]*`|<!--.*?-->");

    /** Look like story keys but are not, used only when no project keys are configured. */
    private static final Set<String> NOT_STORY_PREFIXES = Set.of(
            "SHA", "UTF", "ISO", "RFC", "HTTP", "TLS", "SSL", "AES", "RSA", "MD", "CVE", "GPT", "JDK", "JSR", "PEP", "X");

    private final Set<String> projectKeys;

    public StoryIdExtractor(@Value("${gatemarshal.tracker.project-keys:}") String projectKeys) {
        this.projectKeys = projectKeys == null ? Set.of() : Arrays.stream(projectKeys.split(","))
                .map(String::trim).filter(k -> !k.isEmpty()).map(k -> k.toUpperCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
    }

    /** The configured prefixes, e.g. [PAY, CHK, REF]; empty when any prefix is accepted. */
    public Set<String> getProjectKeys() {
        return projectKeys;
    }

    public StoryReferenceDto extract(PullRequestEventDto pr) {
        return extract(pr.getTitle(), pr.getHeadRef(), pr.getBody());
    }

    public StoryReferenceDto extract(String title, String branch, String description) {
        List<String> inTitle = find(KEY, title);
        List<String> inBranch = find(BRANCH_KEY, branch);
        List<String> inDescription = find(KEY, description == null ? null : IGNORED_IN_DESCRIPTION.matcher(description).replaceAll(" "));

        Set<String> all = new LinkedHashSet<>();
        all.addAll(inTitle);
        all.addAll(inBranch);
        all.addAll(inDescription);

        StoryReferenceDto.StoryReferenceDtoBuilder result = StoryReferenceDto.builder().allKeys(all);
        if (!inTitle.isEmpty()) {
            return result.storyKey(inTitle.get(0)).source(StorySource.TITLE).ambiguous(inTitle.size() > 1).build();
        }
        if (!inBranch.isEmpty()) {
            return result.storyKey(inBranch.get(0)).source(StorySource.BRANCH).ambiguous(inBranch.size() > 1).build();
        }
        if (!inDescription.isEmpty()) {
            return result.storyKey(inDescription.get(0)).source(StorySource.DESCRIPTION).ambiguous(inDescription.size() > 1).build();
        }
        return result.build();
    }

    /** Distinct keys in order, normalised to upper-case prefix + number + optional lower-case letter. */
    private List<String> find(Pattern pattern, String text) {
        List<String> keys = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return keys;
        }
        Matcher m = pattern.matcher(text);
        while (m.find()) {
            String prefix = m.group(1).toUpperCase(Locale.ROOT);
            if (!accepted(prefix)) {
                continue;
            }
            String key = prefix + "-" + m.group(2) + (m.group(3) == null ? "" : m.group(3));
            if (!keys.contains(key)) {
                keys.add(key);
            }
        }
        return keys;
    }

    private boolean accepted(String prefix) {
        if (!projectKeys.isEmpty()) {
            return projectKeys.contains(prefix);
        }
        return !NOT_STORY_PREFIXES.contains(prefix) && !prefix.chars().allMatch(Character::isDigit);
    }
}
