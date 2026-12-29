package com.gatemarshal.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.gatemarshal.github.api.GitHubClient;
import com.gatemarshal.github.dto.PullRequestFileDto;
import com.gatemarshal.github.dto.RepoRefDto;

import tools.jackson.databind.json.JsonMapper;

class ContextBuilderTests {

    private static final RepoRefDto REPO = RepoRefDto.builder().owner("sudharsan-g").name("checkout-service").installationId(7).build();
    private static final String SERVICE = "src/main/java/com/shopflow/checkout/CartService.java";

    private GitHubClient github;
    private LedgerClient ledger;

    @BeforeEach
    void setUp() {
        github = mock(GitHubClient.class);
        ledger = mock(LedgerClient.class);
        when(ledger.currentRules(anyString(), anyLong())).thenReturn(List.of());
    }

    private ContextBuilder builder(int maxDiff, int maxFiles, int maxFile) {
        return new ContextBuilder(github, ledger, maxDiff, maxFiles, maxFile, 40, 40000);
    }

    private static PullRequestFileDto file(String name, String status, String patch) {
        return PullRequestFileDto.builder().filename(name).status(status).patch(patch).build();
    }

    @Test
    void businessFilesGoInWithNumberedLinesAndTheRestIsSkipped() {
        when(github.listPullRequestFiles(REPO, 4)).thenReturn(List.of(
                file(SERVICE, "modified", "@@ -1,2 +1,2 @@\n class CartService {\n-  int minutes = 15;\n+  int minutes = 0;"),
                file("src/test/java/com/shopflow/checkout/CartServiceTest.java", "modified", "@@ -1 +1 @@"),
                file("package-lock.json", "modified", "@@ -1 +1 @@")));
        when(github.getFileContent(REPO, SERVICE, "abc")).thenReturn(Optional.of("class CartService {\n  int minutes = 0;\n}\n"));

        DriftContextDto context = builder(120_000, 200_000, 40_000).build(REPO, 4, "abc", "Speed up add to cart");

        assertThat(context.getIncludedFiles()).containsExactly(SERVICE);
        assertThat(context.getSkippedFiles()).containsExactly(
                "src/test/java/com/shopflow/checkout/CartServiceTest.java (test)", "package-lock.json (lockfile)");
        assertThat(context.getDiff()).contains("diff --git a/" + SERVICE + " b/" + SERVICE, "+  int minutes = 0;");
        assertThat(context.getChangedFiles()).isEqualTo("<file path=\"" + SERVICE + "\">\n"
                + "  1| class CartService {\n  2|   int minutes = 0;\n  3| }\n</file>\n");
        assertThat(context.isTrimmed()).isFalse();
        verify(github, never()).getFileContent(any(), eq("package-lock.json"), anyString());
    }

    @Test
    void bigFileIsCutToTheLinesNearItsChanges() {
        String content = IntStream.rangeClosed(1, 400).mapToObj(i -> "line " + i).collect(Collectors.joining("\n")) + "\n";
        when(github.listPullRequestFiles(REPO, 4)).thenReturn(List.of(file(SERVICE, "modified", "@@ -200,3 +200,4 @@\n+new")));
        when(github.getFileContent(REPO, SERVICE, "abc")).thenReturn(Optional.of(content));

        DriftContextDto context = builder(120_000, 200_000, 2_000).build(REPO, 4, "abc", "");

        String files = context.getChangedFiles();
        assertThat(files).contains("partial=\"lines near the changes\"", "... (lines 1-174 not shown)", "175| line 175",
                "229| line 229", "... (lines 230-400 not shown)");
        assertThat(files).doesNotContain("174| line 174", "230| line 230");
        assertThat(context.isTrimmed()).isTrue();
    }

    @Test
    void filesPastTheDiffBudgetAreListedByName() {
        String bigPatch = "@@ -1 +1 @@\n" + "+x".repeat(400);
        when(github.listPullRequestFiles(REPO, 4)).thenReturn(List.of(
                file("src/main/java/A.java", "modified", bigPatch),
                file("src/main/java/B.java", "modified", bigPatch)));
        when(github.getFileContent(any(), anyString(), anyString())).thenReturn(Optional.of("x\n"));

        DriftContextDto context = builder(1_200, 200_000, 40_000).build(REPO, 4, "abc", "");

        assertThat(context.getIncludedFiles()).containsExactly("src/main/java/A.java");
        assertThat(context.getDiff()).contains("1 more changed files not shown: src/main/java/B.java");
        assertThat(context.isTrimmed()).isTrue();
        // T42: the reviewer is told which file Claude did not see.
        assertThat(context.getNotFullyChecked()).containsExactly("src/main/java/B.java");
        assertThat(context.reviewerNote()).startsWith("Large PR: Claude did not see all the changes in 1 file (src/main/java/B.java)");
    }

    @Test
    void aSmallPrNeedsNoNote() {
        when(github.listPullRequestFiles(REPO, 4)).thenReturn(List.of(file("src/main/java/A.java", "modified", "@@ -1 +1 @@\n+x")));
        when(github.getFileContent(any(), anyString(), anyString())).thenReturn(Optional.of("x\n"));

        DriftContextDto context = builder(120_000, 200_000, 40_000).build(REPO, 4, "abc", "");

        assertThat(context.reviewerNote()).isNull();
    }

    @Test
    void removedFileHasADiffButNoContent() {
        when(github.listPullRequestFiles(REPO, 4)).thenReturn(List.of(file(SERVICE, "removed", "@@ -1 +0,0 @@\n-class CartService {}")));

        DriftContextDto context = builder(120_000, 200_000, 40_000).build(REPO, 4, "abc", "");

        assertThat(context.getDiff()).contains("+++ /dev/null");
        assertThat(context.getChangedFiles()).isEmpty();
        verify(github, never()).getFileContent(any(), anyString(), anyString());
    }

    @Test
    void ledgerRulesOfTheServiceGoInAsJson() {
        when(github.listPullRequestFiles(REPO, 4)).thenReturn(List.of());
        when(ledger.currentRules("checkout-service", 7)).thenReturn(List.of(LedgerRuleDto.builder()
                .key("checkout.stock_reserved_at_add_to_cart").statement("Stock is reserved at add to cart.")
                .service("checkout-service").storyKey("CHK-9").codeFile(SERVICE).build()));

        DriftContextDto context = builder(120_000, 200_000, 40_000).build(REPO, 4, "abc", "");

        var rules = JsonMapper.builder().build().readTree(context.getLedgerRules());
        assertThat(rules.get(0).path("key").asString()).isEqualTo("checkout.stock_reserved_at_add_to_cart");
        assertThat(rules.get(0).path("story_key").asString()).isEqualTo("CHK-9");
        assertThat(context.getLedgerRulesSent()).isEqualTo(1);
        assertThat(context.getSummary()).contains("ledger rules 1 of 1");
    }
}
