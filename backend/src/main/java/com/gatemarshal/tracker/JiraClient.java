package com.gatemarshal.tracker;

import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Jira Cloud as the work tracker (T15). Signs in with an Atlassian email and API token (Basic).
 * Reads a story with its plan comment, epic, siblings and sprint, and can comment on it.
 */
@Slf4j
@Component
public class JiraClient implements TrackerClient {

    static final String PLAN_PREFIX = "Plan:";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_SIBLINGS = 50;

    private final RestClient http;
    private final String baseUrl;
    private final String sprintField;
    private final boolean configured;

    @Autowired
    public JiraClient(@Value("${gatemarshal.tracker.base-url:}") String baseUrl,
            @Value("${gatemarshal.tracker.email:}") String email,
            @Value("${gatemarshal.tracker.api-token:}") String apiToken,
            @Value("${gatemarshal.tracker.sprint-field:customfield_10020}") String sprintField) {
        this(RestClient.builder().requestFactory(requestFactory()), baseUrl, email, apiToken, sprintField);
    }

    JiraClient(RestClient.Builder builder, String baseUrl, String email, String apiToken, String sprintField) {
        this.baseUrl = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
        this.sprintField = sprintField;
        this.configured = !this.baseUrl.isBlank() && notBlank(email) && notBlank(apiToken);
        RestClient.Builder b = builder.defaultHeader("Accept", "application/json").defaultHeader("User-Agent", "GateMarshal");
        if (configured) {
            String basic = Base64.getEncoder().encodeToString((email + ":" + apiToken).getBytes(StandardCharsets.UTF_8));
            b = b.baseUrl(this.baseUrl).defaultHeader("Authorization", "Basic " + basic);
        }
        this.http = b.build();
    }

    private static JdkClientHttpRequestFactory requestFactory() {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        factory.setReadTimeout(Duration.ofSeconds(20));
        return factory;
    }

    @Override
    public boolean isConfigured() {
        return configured;
    }

    @Override
    public String getDescription() {
        return configured ? "Jira (" + baseUrl + ")" : "no tracker (Jira is not configured)";
    }

    /** Signs in and returns the account's display name. Used at startup to check the settings. */
    public String getAccountName() {
        return JiraIssue.text(JSON.readTree(call(HttpMethod.GET, URI.create("/rest/api/3/myself"), null)), "displayName");
    }

    @Override
    public Optional<StoryDto> findStory(String key) {
        requireConfigured();
        String fields = "summary,issuetype,status,description,labels,parent,issuelinks," + sprintField;
        URI uri = UriComponentsBuilder.fromPath("/rest/api/3/issue/{key}").queryParam("fields", fields)
                .buildAndExpand(key).encode().toUri();
        String body;
        try {
            body = call(HttpMethod.GET, uri, null);
        } catch (TrackerException e) {
            if (e.getStatus() == 404) {
                return Optional.empty();
            }
            throw e;
        }
        JiraIssue issue = new JiraIssue(JSON.readTree(body), sprintField);

        String epicKey = issue.getParentEpicKey();
        String epicSummary = epicKey != null ? issue.getParentSummary() : null;
        if (epicKey == null && !issue.getLinkedEpics().isEmpty()) {
            StorySummaryDto linked = issue.getLinkedEpics().get(0);
            epicKey = linked.getKey();
            epicSummary = linked.getSummary();
        }
        if (epicKey == null) {
            epicKey = issue.getEpicKeyFromLabel();
        }

        StoryDto.StoryDtoBuilder story = StoryDto.builder()
                .key(issue.getKey())
                .summary(issue.getSummary())
                .type(issue.getType())
                .status(issue.getStatus())
                .statusCategory(issue.getStatusCategory())
                .description(issue.getDescription())
                .plan(findPlan(issue.getKey()))
                .labels(issue.getLabels())
                .epicKey(epicKey)
                .epicSummary(epicSummary)
                .sprintName(issue.getSprintName())
                .sprintState(issue.getSprintState())
                .url(baseUrl + "/browse/" + issue.getKey());
        if (epicKey != null) {
            List<StorySummaryDto> family = findSiblings(epicKey, issue.getKey());
            for (StorySummaryDto member : family) {
                if (member.getKey().equals(epicKey)) {
                    story.epicDescription(member.getDescription());
                    if (epicSummary == null) {
                        story.epicSummary(member.getSummary());
                    }
                } else {
                    story.sibling(member);
                }
            }
        }
        return Optional.of(story.build());
    }

    /** The first comment that starts with "Plan:". */
    String findPlan(String key) {
        URI uri = UriComponentsBuilder.fromPath("/rest/api/3/issue/{key}/comment")
                .queryParam("orderBy", "created").queryParam("maxResults", 50)
                .buildAndExpand(key).encode().toUri();
        for (JsonNode comment : JSON.readTree(call(HttpMethod.GET, uri, null)).path("comments")) {
            String text = AdfText.toText(comment.path("body"));
            if (text.startsWith(PLAN_PREFIX)) {
                return text;
            }
        }
        return null;
    }

    /**
     * The epic itself and its other stories in any project (labelled epic-KEY, or children of the
     * epic), with descriptions; the caller tells the epic apart by its key.
     */
    List<StorySummaryDto> findSiblings(String epicKey, String exceptKey) {
        ObjectNode query = JSON.createObjectNode();
        query.put("jql", "(labels = \"epic-" + epicKey + "\" OR parent = " + epicKey + " OR key = " + epicKey
                + ") AND key != " + exceptKey + " ORDER BY key");
        query.put("maxResults", MAX_SIBLINGS);
        ArrayNode fields = query.putArray("fields");
        fields.add("summary").add("issuetype").add("status").add("labels").add("description");
        JsonNode found = JSON.readTree(call(HttpMethod.POST, URI.create("/rest/api/3/search/jql"), query));
        List<StorySummaryDto> siblings = new ArrayList<>();
        for (JsonNode node : found.path("issues")) {
            JiraIssue sibling = new JiraIssue(node, sprintField);
            siblings.add(StorySummaryDto.builder()
                    .key(sibling.getKey())
                    .summary(sibling.getSummary())
                    .type(sibling.getType())
                    .status(sibling.getStatus())
                    .statusCategory(sibling.getStatusCategory())
                    .service(sibling.getService())
                    .description(sibling.getDescription())
                    .build());
        }
        return siblings;
    }

    @Override
    public void addComment(String key, String text) {
        requireConfigured();
        ObjectNode body = JSON.createObjectNode();
        ObjectNode doc = body.putObject("body");
        doc.put("type", "doc").put("version", 1);
        ArrayNode content = doc.putArray("content");
        for (String paragraph : text.split("\n\n")) {
            ObjectNode p = content.addObject().put("type", "paragraph");
            p.putArray("content").addObject().put("type", "text").put("text", paragraph);
        }
        URI uri = UriComponentsBuilder.fromPath("/rest/api/3/issue/{key}/comment").buildAndExpand(key).encode().toUri();
        call(HttpMethod.POST, uri, body);
    }

    private void requireConfigured() {
        if (!configured) {
            throw new IllegalStateException("Jira is not configured: set JIRA_BASE_URL, JIRA_EMAIL and JIRA_API_TOKEN");
        }
    }

    private String call(HttpMethod method, URI uri, ObjectNode body) {
        try {
            RestClient.RequestBodySpec request = http.method(method).uri(uri);
            if (body != null) {
                request = request.contentType(MediaType.APPLICATION_JSON).body(JSON.writeValueAsString(body));
            }
            String response = request.retrieve().body(String.class);
            return response == null ? "{}" : response;
        } catch (RestClientResponseException e) {
            throw new TrackerException("Jira " + method + " " + uri.getPath() + " failed: HTTP " + e.getStatusCode().value()
                    + " " + abbreviate(e.getResponseBodyAsString()), e.getStatusCode().value(), e);
        } catch (ResourceAccessException e) {
            throw new TrackerException("Cannot reach Jira at " + baseUrl + ": " + e.getMessage(), 0, e);
        }
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        String oneLine = text.replaceAll("\\s+", " ").strip();
        return oneLine.length() > 300 ? oneLine.substring(0, 300) + "..." : oneLine;
    }
}
