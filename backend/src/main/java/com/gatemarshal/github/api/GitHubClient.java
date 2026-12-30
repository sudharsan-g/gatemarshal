package com.gatemarshal.github.api;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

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

import com.gatemarshal.github.dto.CheckRunActionDto;
import com.gatemarshal.github.dto.CheckRunDto;
import com.gatemarshal.github.dto.CheckRunRequestDto;
import com.gatemarshal.github.dto.GitHubAppDto;
import com.gatemarshal.github.dto.IssueCommentDto;
import com.gatemarshal.github.dto.PullRequestDto;
import com.gatemarshal.github.dto.PullRequestFileDto;
import com.gatemarshal.github.dto.RepoRefDto;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * GateMarshal's calls to the GitHub REST API, made as the App's installation on each repo.
 * Every method takes the {@link RepoRefDto} from the webhook, which carries the installation ID.
 */
@Slf4j
@Component
public class GitHubClient {

    static final String API_VERSION = "2022-11-28";
    /** GitHub's limit for check run summary and text. */
    static final int MAX_OUTPUT_CHARS = 65_535;
    /** Hidden marker that identifies GateMarshal's own PR comment, so it is updated instead of repeated. */
    public static final String COMMENT_MARKER = "<!-- gatemarshal:drift-check -->";

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int PAGE_SIZE = 100;
    private static final int MAX_PAGES = 30;
    private static final Duration TOKEN_REFRESH_MARGIN = Duration.ofMinutes(5);
    private static final String TRUNCATED = "\n\n... (truncated)";

    private final RestClient http;
    private final GitHubAppJwtFactory jwt;
    private final Clock clock;
    private final Map<Long, InstallationToken> tokens = new ConcurrentHashMap<>();

    @Autowired
    public GitHubClient(GitHubAppJwtFactory jwt, Clock clock,
            @Value("${gatemarshal.github.api-url:https://api.github.com}") String apiUrl) {
        this(RestClient.builder().requestFactory(requestFactory()), jwt, clock, apiUrl);
    }

    GitHubClient(RestClient.Builder builder, GitHubAppJwtFactory jwt, Clock clock, String apiUrl) {
        this.http = builder
                .baseUrl(apiUrl)
                .defaultHeader("Accept", "application/vnd.github+json")
                .defaultHeader("X-GitHub-Api-Version", API_VERSION)
                .defaultHeader("User-Agent", "GateMarshal")
                .build();
        this.jwt = jwt;
        this.clock = clock;
    }

    private static JdkClientHttpRequestFactory requestFactory() {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        factory.setReadTimeout(Duration.ofSeconds(30));
        return factory;
    }

    // ---- App ----

    /** The App the private key belongs to. Used at startup to check the key and App ID work. */
    public GitHubAppDto getAuthenticatedApp() {
        JsonNode app = JSON.readTree(call(HttpMethod.GET, URI.create("/app"), "Bearer " + jwt.createJwt(), null, null));
        return GitHubAppDto.builder()
                .id(app.path("id").asLong())
                .slug(app.path("slug").asString())
                .name(app.path("name").asString())
                .build();
    }

    /** The App's installation on a repo, for checks run outside a webhook (eval harness, T21). */
    public long getRepoInstallationId(String owner, String name) {
        URI uri = UriComponentsBuilder.newInstance().pathSegment("repos", owner, name, "installation").build().toUri();
        return JSON.readTree(call(HttpMethod.GET, uri, "Bearer " + jwt.createJwt(), null, null)).path("id").asLong();
    }

    // ---- commits ----

    /**
     * The commit a branch points to; a full SHA is returned as is. The branch name goes in as
     * path segments, so "story/x" is not sent as one encoded segment (GitHub reads that as a SHA).
     */
    public String resolveCommit(RepoRefDto repo, String ref) {
        if (ref.matches("[0-9a-f]{40}")) {
            return ref;
        }
        List<String> segments = new ArrayList<>(List.of("git", "ref", "heads"));
        segments.addAll(List.of(ref.split("/")));
        JsonNode found = JSON.readTree(get(repo, path(repo, segments.toArray(String[]::new)), null));
        return text(found.path("object"), "sha");
    }

    /**
     * Commits {@code files} (path to new text) on top of {@code parent}, the commit {@code branch}
     * points to, and moves the branch to the new commit. Fails with HTTP 422 when the branch has
     * moved on since {@code parent} (someone else committed): the caller reads again and retries.
     *
     * @return the new commit's SHA
     */
    public String commitFiles(RepoRefDto repo, String branch, String parent, java.util.Map<String, String> files,
            String message) {
        String baseTree = text(JSON.readTree(get(repo, path(repo, "git", "commits", parent), null)).path("tree"), "sha");
        ObjectNode tree = JSON.createObjectNode().put("base_tree", baseTree);
        tools.jackson.databind.node.ArrayNode entries = tree.putArray("tree");
        files.forEach((file, content) -> entries.addObject().put("path", file).put("mode", "100644").put("type", "blob")
                .put("content", content));
        String treeSha = text(JSON.readTree(send(repo, HttpMethod.POST, path(repo, "git", "trees"), tree)), "sha");
        ObjectNode commit = JSON.createObjectNode().put("message", message).put("tree", treeSha);
        commit.putArray("parents").add(parent);
        String commitSha = text(JSON.readTree(send(repo, HttpMethod.POST, path(repo, "git", "commits"), commit)), "sha");
        List<String> ref = new ArrayList<>(List.of("git", "refs", "heads"));
        ref.addAll(List.of(branch.split("/")));
        send(repo, HttpMethod.PATCH, path(repo, ref.toArray(String[]::new)),
                JSON.createObjectNode().put("sha", commitSha).put("force", false));
        return commitSha;
    }

    /**
     * Files changed from {@code base} to {@code head} (three-dot: since their merge base), in the
     * same shape as a PR's files. GitHub lists at most 300 files here.
     */
    public List<PullRequestFileDto> compareFiles(RepoRefDto repo, String base, String head) {
        JsonNode compare = JSON.readTree(get(repo, path(repo, "compare", base + "..." + head), null));
        List<PullRequestFileDto> files = new ArrayList<>();
        for (JsonNode f : compare.path("files")) {
            files.add(PullRequestFileDto.builder()
                    .filename(text(f, "filename"))
                    .previousFilename(text(f, "previous_filename"))
                    .status(text(f, "status"))
                    .additions(f.path("additions").asInt())
                    .deletions(f.path("deletions").asInt())
                    .patch(text(f, "patch"))
                    .build());
        }
        return files;
    }

    // ---- pull requests ----

    public PullRequestDto getPullRequest(RepoRefDto repo, int number) {
        JsonNode pr = JSON.readTree(get(repo, path(repo, "pulls", String.valueOf(number)), null));
        return PullRequestDto.builder()
                .number(pr.path("number").asInt())
                .state(text(pr, "state"))
                .merged(pr.path("merged").asBoolean(false))
                .title(text(pr, "title"))
                .body(text(pr, "body"))
                .draft(pr.path("draft").asBoolean(false))
                .headRef(text(pr.path("head"), "ref"))
                .headSha(text(pr.path("head"), "sha"))
                .baseRef(text(pr.path("base"), "ref"))
                .authorLogin(text(pr.path("user"), "login"))
                .authorType(text(pr.path("user"), "type"))
                .labels(labelNames(pr))
                .htmlUrl(text(pr, "html_url"))
                .build();
    }

    private static List<String> labelNames(JsonNode pr) {
        List<String> names = new ArrayList<>();
        for (JsonNode label : pr.path("labels")) {
            String name = text(label, "name");
            if (name != null) {
                names.add(name);
            }
        }
        return names;
    }

    /** Every changed file, following pagination (GitHub stops listing at 3,000 files). */
    public List<PullRequestFileDto> listPullRequestFiles(RepoRefDto repo, int number) {
        List<PullRequestFileDto> files = new ArrayList<>();
        for (int page = 1; page <= MAX_PAGES; page++) {
            URI uri = UriComponentsBuilder.fromUri(path(repo, "pulls", String.valueOf(number), "files"))
                    .queryParam("per_page", PAGE_SIZE).queryParam("page", page).build().toUri();
            JsonNode batch = JSON.readTree(get(repo, uri, null));
            for (JsonNode f : batch) {
                files.add(PullRequestFileDto.builder()
                        .filename(text(f, "filename"))
                        .previousFilename(text(f, "previous_filename"))
                        .status(text(f, "status"))
                        .additions(f.path("additions").asInt())
                        .deletions(f.path("deletions").asInt())
                        .patch(text(f, "patch"))
                        .build());
            }
            if (batch.size() < PAGE_SIZE) {
                break;
            }
        }
        return files;
    }

    /**
     * The whole PR as one unified diff. GitHub refuses very large diffs (406 or 422); callers
     * fall back to {@link #listPullRequestFiles} or a neutral check (T42).
     */
    public String getPullRequestDiff(RepoRefDto repo, int number) {
        return get(repo, path(repo, "pulls", String.valueOf(number)), "application/vnd.github.diff");
    }

    /** A file's text at a commit, or empty if it does not exist there (e.g. deleted by the PR). */
    public Optional<String> getFileContent(RepoRefDto repo, String filePath, String ref) {
        List<String> segments = new ArrayList<>(List.of("repos", repo.getOwner(), repo.getName(), "contents"));
        segments.addAll(List.of(filePath.split("/")));
        URI uri = UriComponentsBuilder.newInstance().pathSegment(segments.toArray(String[]::new))
                .queryParam("ref", ref).encode().build().toUri();
        try {
            return Optional.of(get(repo, uri, "application/vnd.github.raw+json"));
        } catch (GitHubApiException e) {
            if (e.getStatus() == 404) {
                return Optional.empty();
            }
            throw e;
        }
    }

    /** The paths of the files at a commit, with their sizes in bytes, for the day-one baseline (T39). */
    public Map<String, Long> listFiles(RepoRefDto repo, String commit) {
        URI uri = UriComponentsBuilder.fromUri(path(repo, "git", "trees", commit)).queryParam("recursive", "1").build().toUri();
        JsonNode tree = JSON.readTree(get(repo, uri, null));
        if (tree.path("truncated").asBoolean(false)) {
            log.warn("{}: the file list at {} is truncated by GitHub; the baseline reads what it got", repo.getFullName(), commit);
        }
        Map<String, Long> files = new java.util.TreeMap<>();
        for (JsonNode entry : tree.path("tree")) {
            if ("blob".equals(text(entry, "type"))) {
                files.put(text(entry, "path"), entry.path("size").asLong());
            }
        }
        return files;
    }

    /** The repository's default branch, e.g. "main". */
    public String getDefaultBranch(RepoRefDto repo) {
        return text(JSON.readTree(get(repo, path(repo), null)), "default_branch");
    }

    // ---- issues ----

    /** Opens an issue, e.g. the baseline review (T39). Returns its number and link. */
    public IssueCommentDto createIssue(RepoRefDto repo, String title, String body) {
        ObjectNode payload = JSON.createObjectNode().put("title", title).put("body", body);
        JsonNode issue = JSON.readTree(send(repo, HttpMethod.POST, path(repo, "issues"), payload));
        return IssueCommentDto.builder().id(issue.path("number").asLong()).body(text(issue, "body"))
                .htmlUrl(text(issue, "html_url")).build();
    }

    /** The issue's or PR's link on github.com. */
    public String getIssueUrl(RepoRefDto repo, int number) {
        return text(JSON.readTree(get(repo, path(repo, "issues", String.valueOf(number)), null)), "html_url");
    }

    public void closeIssue(RepoRefDto repo, int number) {
        send(repo, HttpMethod.PATCH, path(repo, "issues", String.valueOf(number)),
                JSON.createObjectNode().put("state", "closed").put("state_reason", "completed"));
    }

    // ---- check runs ----

    public CheckRunDto createCheckRun(RepoRefDto repo, CheckRunRequestDto request) {
        if (request.getName() == null || request.getHeadSha() == null) {
            throw new IllegalArgumentException("A new check run needs a name and a head SHA");
        }
        return toCheckRun(send(repo, HttpMethod.POST, path(repo, "check-runs"), checkRunBody(request)));
    }

    public CheckRunDto updateCheckRun(RepoRefDto repo, long checkRunId, CheckRunRequestDto request) {
        return toCheckRun(send(repo, HttpMethod.PATCH, path(repo, "check-runs", String.valueOf(checkRunId)),
                checkRunBody(request)));
    }

    // ---- PR comment ----

    /**
     * Posts GateMarshal's comment on the PR, or edits it if the App already posted one, so each PR
     * has a single up-to-date GateMarshal comment. The hidden marker is added to the body.
     */
    public IssueCommentDto upsertPullRequestComment(RepoRefDto repo, int number, String body) {
        String markedBody = body.contains(COMMENT_MARKER) ? body : COMMENT_MARKER + "\n" + body;
        ObjectNode payload = JSON.createObjectNode().put("body", markedBody);
        Optional<Long> existing = findOwnComment(repo, number);
        String response = existing.isPresent()
                ? send(repo, HttpMethod.PATCH, path(repo, "issues", "comments", String.valueOf(existing.get())), payload)
                : send(repo, HttpMethod.POST, path(repo, "issues", String.valueOf(number), "comments"), payload);
        JsonNode comment = JSON.readTree(response);
        return IssueCommentDto.builder()
                .id(comment.path("id").asLong())
                .body(text(comment, "body"))
                .htmlUrl(text(comment, "html_url"))
                .build();
    }

    /** GateMarshal's comment on the PR, with its body, or empty if it has not posted one. */
    public Optional<IssueCommentDto> getGateMarshalComment(RepoRefDto repo, int number) {
        return findOwnCommentNode(repo, number).map(c -> IssueCommentDto.builder()
                .id(c.path("id").asLong()).body(text(c, "body")).htmlUrl(text(c, "html_url")).build());
    }

    /** A new comment on the PR, e.g. GateMarshal's answer to a command. It has no marker, so it is never edited later. */
    public IssueCommentDto postPullRequestComment(RepoRefDto repo, int number, String body) {
        ObjectNode payload = JSON.createObjectNode().put("body", body);
        JsonNode comment = JSON.readTree(send(repo, HttpMethod.POST, path(repo, "issues", String.valueOf(number), "comments"), payload));
        return IssueCommentDto.builder()
                .id(comment.path("id").asLong())
                .body(text(comment, "body"))
                .htmlUrl(text(comment, "html_url"))
                .build();
    }

    private Optional<Long> findOwnComment(RepoRefDto repo, int number) {
        return findOwnCommentNode(repo, number).map(c -> c.path("id").asLong());
    }

    /** Our comment is one with the marker that this App posted; a human copying the marker does not count. */
    private Optional<JsonNode> findOwnCommentNode(RepoRefDto repo, int number) {
        for (int page = 1; page <= MAX_PAGES; page++) {
            URI uri = UriComponentsBuilder.fromUri(path(repo, "issues", String.valueOf(number), "comments"))
                    .queryParam("per_page", PAGE_SIZE).queryParam("page", page).build().toUri();
            JsonNode batch = JSON.readTree(get(repo, uri, null));
            for (JsonNode c : batch) {
                boolean ours = c.path("performed_via_github_app").path("id").asString("").equals(jwt.getAppId());
                String text = text(c, "body");
                if (ours && text != null && text.contains(COMMENT_MARKER)) {
                    return Optional.of(c);
                }
            }
            if (batch.size() < PAGE_SIZE) {
                break;
            }
        }
        return Optional.empty();
    }

    // ---- request building ----

    static ObjectNode checkRunBody(CheckRunRequestDto r) {
        ObjectNode body = JSON.createObjectNode();
        putIfSet(body, "name", r.getName());
        putIfSet(body, "head_sha", r.getHeadSha());
        putIfSet(body, "external_id", r.getExternalId());
        putIfSet(body, "details_url", r.getDetailsUrl());
        if (r.getStatus() != null) {
            body.put("status", r.getStatus().apiValue());
        }
        if (r.getConclusion() != null) {
            body.put("conclusion", r.getConclusion().apiValue());
        }
        if (r.getTitle() != null || r.getSummary() != null || r.getText() != null) {
            ObjectNode output = body.putObject("output");
            putIfSet(output, "title", r.getTitle());
            putIfSet(output, "summary", truncate(r.getSummary()));
            putIfSet(output, "text", truncate(r.getText()));
        }
        if (!r.getActions().isEmpty()) {
            if (r.getActions().size() > 3) {
                throw new IllegalArgumentException("GitHub allows at most 3 check run buttons");
            }
            ArrayNode actions = body.putArray("actions");
            for (CheckRunActionDto a : r.getActions()) {
                requireLength("label", a.getLabel(), 20);
                requireLength("description", a.getDescription(), 40);
                requireLength("identifier", a.getIdentifier(), 20);
                actions.addObject()
                        .put("label", a.getLabel())
                        .put("description", a.getDescription())
                        .put("identifier", a.getIdentifier());
            }
        }
        return body;
    }

    private static CheckRunDto toCheckRun(String response) {
        JsonNode run = JSON.readTree(response);
        return CheckRunDto.builder()
                .id(run.path("id").asLong())
                .status(text(run, "status"))
                .conclusion(text(run, "conclusion"))
                .htmlUrl(text(run, "html_url"))
                .build();
    }

    private static void requireLength(String field, String value, int max) {
        if (value == null || value.isBlank() || value.length() > max) {
            throw new IllegalArgumentException("Check run button " + field + " must be 1-" + max + " characters: " + value);
        }
    }

    private static String truncate(String value) {
        if (value == null || value.length() <= MAX_OUTPUT_CHARS) {
            return value;
        }
        return value.substring(0, MAX_OUTPUT_CHARS - TRUNCATED.length()) + TRUNCATED;
    }

    private static void putIfSet(ObjectNode node, String field, String value) {
        if (value != null) {
            node.put(field, value);
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asString();
    }

    private static URI path(RepoRefDto repo, String... rest) {
        List<String> segments = new ArrayList<>(List.of("repos", repo.getOwner(), repo.getName()));
        segments.addAll(List.of(rest));
        return UriComponentsBuilder.newInstance().pathSegment(segments.toArray(String[]::new)).encode().build().toUri();
    }

    // ---- HTTP ----

    private String get(RepoRefDto repo, URI uri, String accept) {
        return call(HttpMethod.GET, uri, "Bearer " + installationToken(repo.getInstallationId()), accept, null);
    }

    private String send(RepoRefDto repo, HttpMethod method, URI uri, ObjectNode body) {
        return call(method, uri, "Bearer " + installationToken(repo.getInstallationId()), null, body);
    }

    private String call(HttpMethod method, URI uri, String authorization, String accept, ObjectNode body) {
        try {
            RestClient.RequestBodySpec request = http.method(method).uri(uri.toString())
                    .header("Authorization", authorization);
            if (accept != null) {
                request.header("Accept", accept);
            }
            if (body != null) {
                request.contentType(MediaType.APPLICATION_JSON).body(JSON.writeValueAsString(body));
            }
            String response = request.retrieve().body(String.class);
            return response == null ? "" : response;
        } catch (RestClientResponseException e) {
            throw new GitHubApiException("GitHub " + method + " " + uri.getPath() + " failed: "
                    + e.getStatusCode().value() + " " + abbreviate(e.getResponseBodyAsString()), e.getStatusCode().value(), e);
        } catch (ResourceAccessException e) {
            throw new GitHubApiException("GitHub " + method + " " + uri.getPath() + " unreachable: " + e.getMessage(), 0, e);
        }
    }

    private static String abbreviate(String text) {
        return text == null || text.length() <= 300 ? text : text.substring(0, 300) + "...";
    }

    // ---- installation tokens ----

    /** Installation tokens last an hour; reuse one until 5 minutes before it expires. */
    String installationToken(long installationId) {
        if (installationId <= 0) {
            throw new IllegalArgumentException("Webhook carried no installation ID");
        }
        InstallationToken cached = tokens.get(installationId);
        if (cached != null && clock.instant().isBefore(cached.getExpiresAt().minus(TOKEN_REFRESH_MARGIN))) {
            return cached.getValue();
        }
        URI uri = UriComponentsBuilder.newInstance()
                .pathSegment("app", "installations", String.valueOf(installationId), "access_tokens").build().toUri();
        JsonNode response = JSON.readTree(call(HttpMethod.POST, uri, "Bearer " + jwt.createJwt(), null, JSON.createObjectNode()));
        InstallationToken token = new InstallationToken(response.path("token").asString(),
                Instant.parse(response.path("expires_at").asString()));
        tokens.put(installationId, token);
        log.debug("New installation token for installation {}, expires {}", installationId, token.getExpiresAt());
        return token.getValue();
    }

    @lombok.Value
    private static class InstallationToken {
        String value;
        Instant expiresAt;
    }
}
