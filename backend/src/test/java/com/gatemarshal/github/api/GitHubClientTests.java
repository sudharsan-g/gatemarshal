package com.gatemarshal.github.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.gatemarshal.github.dto.CheckRunActionDto;
import com.gatemarshal.github.dto.CheckRunConclusion;
import com.gatemarshal.github.dto.CheckRunDto;
import com.gatemarshal.github.dto.CheckRunRequestDto;
import com.gatemarshal.github.dto.CheckRunStatus;
import com.gatemarshal.github.dto.IssueCommentDto;
import com.gatemarshal.github.dto.PullRequestDto;
import com.gatemarshal.github.dto.PullRequestFileDto;
import com.gatemarshal.github.dto.RepoRefDto;

class GitHubClientTests {

    private static final String API = "https://api.github.test";
    private static final RepoRefDto REPO = RepoRefDto.builder()
            .owner("sudharsan-g").name("payment-service").installationId(99887766L).build();
    private static final String TOKEN_URL = API + "/app/installations/99887766/access_tokens";
    private static final String TOKEN_JSON = "{\"token\":\"ghs_test\",\"expires_at\":\"2026-12-24T11:00:00Z\"}";

    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-24T10:00:00Z"));
    private final Clock clock = new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now.get(); }
    };

    private MockRestServiceServer server;
    private GitHubClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new GitHubClient(builder, new GitHubAppJwtFactory("6026569", TestKeys.PAIR.getPrivate(), clock), clock, API);
    }

    private void expectToken() {
        server.expect(once(), requestTo(TOKEN_URL)).andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", org.hamcrest.Matchers.startsWith("Bearer ey")))
                .andRespond(withSuccess(TOKEN_JSON, MediaType.APPLICATION_JSON));
    }

    @Test
    void readsPullRequestWithInstallationToken() {
        expectToken();
        server.expect(requestTo(API + "/repos/sudharsan-g/payment-service/pulls/7"))
                .andExpect(header("Authorization", "Bearer ghs_test"))
                .andExpect(header("X-GitHub-Api-Version", "2022-11-28"))
                .andRespond(withSuccess("""
                        {"number":7,"state":"open","title":"PAY-118: limit retries","body":"Implements PAY-118.",
                         "draft":false,"html_url":"https://github.com/x/7","user":{"login":"dev-one"},
                         "head":{"ref":"story/payment-retry-limit","sha":"abc123"},"base":{"ref":"main"}}""",
                        MediaType.APPLICATION_JSON));

        PullRequestDto pr = client.getPullRequest(REPO, 7);
        assertThat(pr.getTitle()).isEqualTo("PAY-118: limit retries");
        assertThat(pr.getHeadSha()).isEqualTo("abc123");
        assertThat(pr.getHeadRef()).isEqualTo("story/payment-retry-limit");
        assertThat(pr.getBaseRef()).isEqualTo("main");
        assertThat(pr.getAuthorLogin()).isEqualTo("dev-one");
        server.verify();
    }

    @Test
    void resolvesABranchWithSlashesThroughTheGitRefsApi() {
        expectToken();
        server.expect(requestTo(API + "/repos/sudharsan-g/payment-service/git/ref/heads/story/payment-gateway-backoff"))
                .andRespond(withSuccess("{\"object\":{\"sha\":\"9617c2c000000000000000000000000000000000\"}}", MediaType.APPLICATION_JSON));

        assertThat(client.resolveCommit(REPO, "story/payment-gateway-backoff")).isEqualTo("9617c2c000000000000000000000000000000000");
        assertThat(client.resolveCommit(REPO, "fe39099cd98d6e3b4a2b1d2c3e4f5a6b7c8d9e0f")).isEqualTo("fe39099cd98d6e3b4a2b1d2c3e4f5a6b7c8d9e0f");
        server.verify();
    }

    @Test
    void comparesTwoCommitsIntoPrFiles() {
        expectToken();
        server.expect(requestTo(API + "/repos/sudharsan-g/payment-service/compare/aaa...bbb"))
                .andRespond(withSuccess("""
                        {"files":[{"filename":"src/main/java/A.java","status":"modified","additions":2,"deletions":1,"patch":"@@ -1 +1 @@"}]}""",
                        MediaType.APPLICATION_JSON));

        assertThat(client.compareFiles(REPO, "aaa", "bbb")).singleElement().satisfies(f -> {
            assertThat(f.getFilename()).isEqualTo("src/main/java/A.java");
            assertThat(f.getPatch()).isEqualTo("@@ -1 +1 @@");
        });
        server.verify();
    }

    @Test
    void findsTheAppInstallationOfARepoWithTheAppJwt() {
        server.expect(requestTo(API + "/repos/sudharsan-g/refund-service/installation"))
                .andExpect(header("Authorization", org.hamcrest.Matchers.startsWith("Bearer ey")))
                .andRespond(withSuccess("{\"id\":99887766}", MediaType.APPLICATION_JSON));

        assertThat(client.getRepoInstallationId("sudharsan-g", "refund-service")).isEqualTo(99887766L);
        server.verify();
    }

    @Test
    void reusesTokenUntilFiveMinutesBeforeExpiry() {
        expectToken();
        server.expect(requestTo(API + "/repos/sudharsan-g/payment-service/pulls/7")).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(API + "/repos/sudharsan-g/payment-service/pulls/7")).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        client.getPullRequest(REPO, 7);
        now.set(Instant.parse("2026-12-24T10:50:00Z"));
        client.getPullRequest(REPO, 7);
        server.verify();

        server.reset();
        now.set(Instant.parse("2026-12-24T10:56:00Z"));
        expectToken();
        server.expect(requestTo(API + "/repos/sudharsan-g/payment-service/pulls/7")).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        client.getPullRequest(REPO, 7);
        server.verify();
    }

    @Test
    void listsFilesAcrossPages() {
        expectToken();
        String fullPage = IntStream.range(0, 100)
                .mapToObj(i -> "{\"filename\":\"f" + i + ".java\",\"status\":\"modified\",\"additions\":1,\"deletions\":0,\"patch\":\"@@\"}")
                .collect(Collectors.joining(",", "[", "]"));
        server.expect(requestTo(API + "/repos/sudharsan-g/payment-service/pulls/7/files?per_page=100&page=1"))
                .andRespond(withSuccess(fullPage, MediaType.APPLICATION_JSON));
        server.expect(requestTo(API + "/repos/sudharsan-g/payment-service/pulls/7/files?per_page=100&page=2"))
                .andRespond(withSuccess("[{\"filename\":\"img.png\",\"status\":\"added\",\"additions\":0,\"deletions\":0}]",
                        MediaType.APPLICATION_JSON));

        List<PullRequestFileDto> files = client.listPullRequestFiles(REPO, 7);
        assertThat(files).hasSize(101);
        assertThat(files.get(100).getPatch()).isNull();
        server.verify();
    }

    @Test
    void getsDiffAsText() {
        expectToken();
        server.expect(requestTo(API + "/repos/sudharsan-g/payment-service/pulls/7"))
                .andExpect(header("Accept", "application/vnd.github.diff"))
                .andRespond(withSuccess("diff --git a/x b/x\n", MediaType.TEXT_PLAIN));
        assertThat(client.getPullRequestDiff(REPO, 7)).startsWith("diff --git");
        server.verify();
    }

    @Test
    void readsFileAtCommitAndTreatsMissingFileAsEmpty() {
        expectToken();
        String url = API + "/repos/sudharsan-g/payment-service/contents/src/main/java/com/shopflow/payment/PaymentService.java?ref=abc123";
        server.expect(requestTo(url)).andExpect(header("Accept", "application/vnd.github.raw+json"))
                .andRespond(withSuccess("package com.shopflow.payment;", MediaType.TEXT_PLAIN));
        server.expect(requestTo(API + "/repos/sudharsan-g/payment-service/contents/Gone.java?ref=abc123"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThat(client.getFileContent(REPO, "src/main/java/com/shopflow/payment/PaymentService.java", "abc123"))
                .contains("package com.shopflow.payment;");
        assertThat(client.getFileContent(REPO, "Gone.java", "abc123")).isEmpty();
        server.verify();
    }

    @Test
    void createsCompletedCheckRunWithAcceptButton() {
        expectToken();
        server.expect(requestTo(API + "/repos/sudharsan-g/payment-service/check-runs"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("""
                        {"name":"GateMarshal","head_sha":"abc123","status":"completed","conclusion":"failure",
                         "output":{"title":"1 drift","summary":"Timeouts retried forever"},
                         "actions":[{"label":"Accept drift","description":"Merge with the drift recorded","identifier":"accept"}]}""",
                        org.springframework.test.json.JsonCompareMode.STRICT))
                .andRespond(withSuccess("{\"id\":4242,\"status\":\"completed\",\"conclusion\":\"failure\",\"html_url\":\"u\"}",
                        MediaType.APPLICATION_JSON));

        CheckRunDto run = client.createCheckRun(REPO, CheckRunRequestDto.builder()
                .name("GateMarshal").headSha("abc123")
                .status(CheckRunStatus.COMPLETED).conclusion(CheckRunConclusion.FAILURE)
                .title("1 drift").summary("Timeouts retried forever")
                .action(CheckRunActionDto.builder().label("Accept drift")
                        .description("Merge with the drift recorded").identifier("accept").build())
                .build());
        assertThat(run.getId()).isEqualTo(4242L);
        server.verify();
    }

    @Test
    void updateSendsOnlyTheFieldsThatAreSet() {
        expectToken();
        server.expect(requestTo(API + "/repos/sudharsan-g/payment-service/check-runs/4242"))
                .andExpect(method(HttpMethod.PATCH))
                .andExpect(content().json("{\"status\":\"in_progress\"}", org.springframework.test.json.JsonCompareMode.STRICT))
                .andRespond(withSuccess("{\"id\":4242,\"status\":\"in_progress\"}", MediaType.APPLICATION_JSON));
        client.updateCheckRun(REPO, 4242L, CheckRunRequestDto.builder().status(CheckRunStatus.IN_PROGRESS).build());
        server.verify();
    }

    @Test
    void rejectsButtonsGitHubWouldRefuse() {
        CheckRunRequestDto tooLong = CheckRunRequestDto.builder().name("GateMarshal").headSha("abc")
                .action(CheckRunActionDto.builder().label("Accept this drift please").description("d").identifier("accept").build())
                .build();
        assertThatThrownBy(() -> GitHubClient.checkRunBody(tooLong)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void truncatesOversizedCheckText() {
        String huge = "x".repeat(70_000);
        String text = GitHubClient.checkRunBody(CheckRunRequestDto.builder().title("t").summary("s").text(huge).build())
                .path("output").path("text").asString();
        assertThat(text).hasSize(GitHubClient.MAX_OUTPUT_CHARS).endsWith("(truncated)");
    }

    @Test
    void editsOwnCommentInsteadOfPostingAnother() {
        expectToken();
        server.expect(requestTo(API + "/repos/sudharsan-g/payment-service/issues/7/comments?per_page=100&page=1"))
                .andRespond(withSuccess("""
                        [{"id":1,"body":"<!-- gatemarshal:drift-check --> copied by a human","performed_via_github_app":null},
                         {"id":2,"body":"<!-- gatemarshal:drift-check -->\\nold result","performed_via_github_app":{"id":6026569}}]""",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(API + "/repos/sudharsan-g/payment-service/issues/comments/2"))
                .andExpect(method(HttpMethod.PATCH))
                .andExpect(content().json("{\"body\":\"<!-- gatemarshal:drift-check -->\\nnew result\"}"))
                .andRespond(withSuccess("{\"id\":2,\"body\":\"b\",\"html_url\":\"u\"}", MediaType.APPLICATION_JSON));

        IssueCommentDto comment = client.upsertPullRequestComment(REPO, 7, "new result");
        assertThat(comment.getId()).isEqualTo(2L);
        server.verify();
    }

    @Test
    void postsCommentWhenNoneExists() {
        expectToken();
        server.expect(requestTo(API + "/repos/sudharsan-g/payment-service/issues/7/comments?per_page=100&page=1"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
        server.expect(requestTo(API + "/repos/sudharsan-g/payment-service/issues/7/comments"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"id\":9,\"body\":\"b\",\"html_url\":\"u\"}", MediaType.APPLICATION_JSON));
        assertThat(client.upsertPullRequestComment(REPO, 7, "first result").getId()).isEqualTo(9L);
        server.verify();
    }

    @Test
    void apiErrorsCarryTheStatus() {
        expectToken();
        server.expect(requestTo(API + "/repos/sudharsan-g/payment-service/pulls/7"))
                .andRespond(withStatus(HttpStatus.NOT_ACCEPTABLE).body("{\"message\":\"diff too large\"}"));
        assertThatThrownBy(() -> client.getPullRequestDiff(REPO, 7))
                .isInstanceOfSatisfying(GitHubApiException.class, e -> assertThat(e.getStatus()).isEqualTo(406))
                .hasMessageContaining("diff too large");
    }

    @Test
    void missingInstallationIdIsRefused() {
        RepoRefDto noInstallation = RepoRefDto.builder().owner("o").name("r").installationId(0).build();
        assertThatThrownBy(() -> client.getPullRequest(noInstallation, 1)).isInstanceOf(IllegalArgumentException.class);
    }
}
