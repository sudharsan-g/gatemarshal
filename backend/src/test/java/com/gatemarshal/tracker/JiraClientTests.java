package com.gatemarshal.tracker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.hamcrest.Matchers.containsString;

class JiraClientTests {

    private static final String JIRA = "https://shop.atlassian.test";
    private static final String FIELDS = "summary,issuetype,status,description,labels,parent,issuelinks,customfield_10020";
    private static final String AUTH = "Basic "
            + Base64.getEncoder().encodeToString("dev@example.invalid:token-1".getBytes(StandardCharsets.UTF_8));

    private MockRestServiceServer server;
    private JiraClient jira;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        jira = new JiraClient(builder, JIRA + "/", "dev@example.invalid", "token-1", "customfield_10020");
    }

    private void expectIssue(String key, String json) {
        server.expect(requestTo(JIRA + "/rest/api/3/issue/" + key + "?fields=" + FIELDS))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", AUTH))
                .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));
    }

    private void expectComments(String key, String json) {
        server.expect(requestTo(JIRA + "/rest/api/3/issue/" + key + "/comment?orderBy=created&maxResults=50"))
                .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));
    }

    private static String paragraphDoc(String text) {
        return "{\"type\":\"doc\",\"version\":1,\"content\":[{\"type\":\"paragraph\",\"content\":[{\"type\":\"text\",\"text\":\""
                + text + "\"}]}]}";
    }

    @Test
    void readsAStoryWithItsPlanEpicSiblingsAndSprint() {
        expectIssue("CHK-14", """
                {"key":"CHK-14","fields":{
                  "summary":"Speed up add to cart",
                  "issuetype":{"name":"Story"},
                  "status":{"name":"To Do","statusCategory":{"key":"new"}},
                  "description":%s,
                  "labels":["checkout-service","epic-CHK-8","sprint-8"],
                  "parent":{"key":"CHK-8","fields":{"summary":"Cart and order flow","issuetype":{"name":"Epic"}}},
                  "issuelinks":[],
                  "customfield_10020":[{"name":"Sprint 7","state":"closed"},{"name":"Sprint 8","state":"active"}]}}
                """.formatted(paragraphDoc("Adding a product to the cart responds within 200 ms.")));
        expectComments("CHK-14", """
                {"comments":[{"body":%s},{"body":%s}]}
                """.formatted(paragraphDoc("Looks good"), paragraphDoc("Plan: make add-to-cart lighter.")));
        server.expect(requestTo(JIRA + "/rest/api/3/search/jql"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.jql").value(
                        "(labels = \"epic-CHK-8\" OR parent = CHK-8 OR key = CHK-8) AND key != CHK-14 ORDER BY key"))
                .andExpect(jsonPath("$.fields[4]").value("description"))
                .andRespond(withSuccess("""
                        {"issues":[{"key":"CHK-8","fields":{"summary":"Cart and order flow",
                          "issuetype":{"name":"Epic"},"status":{"name":"In Progress","statusCategory":{"key":"indeterminate"}},
                          "description":%s,"labels":["checkout-service","epic-CHK-8"]}},
                          {"key":"CHK-9","fields":{"summary":"Reserve stock when a product is added to the cart",
                          "issuetype":{"name":"Story"},"status":{"name":"Done","statusCategory":{"key":"done"}},
                          "description":%s,"labels":["checkout-service","epic-CHK-8"]}}]}
                        """.formatted(paragraphDoc("A cart never sells stock it does not have."),
                                paragraphDoc("Adding a product reserves one unit for 15 minutes.")), MediaType.APPLICATION_JSON));

        StoryDto story = jira.findStory("CHK-14").orElseThrow();

        assertThat(story.getSummary()).isEqualTo("Speed up add to cart");
        assertThat(story.getStatusCategory()).isEqualTo("new");
        assertThat(story.isDone()).isFalse();
        assertThat(story.getDescription()).isEqualTo("Adding a product to the cart responds within 200 ms.");
        assertThat(story.getPlan()).isEqualTo("Plan: make add-to-cart lighter.");
        assertThat(story.getEpicKey()).isEqualTo("CHK-8");
        assertThat(story.getEpicSummary()).isEqualTo("Cart and order flow");
        assertThat(story.getSprintName()).isEqualTo("Sprint 8");
        assertThat(story.getSprintState()).isEqualTo("active");
        assertThat(story.getUrl()).isEqualTo(JIRA + "/browse/CHK-14");
        assertThat(story.getEpicDescription()).isEqualTo("A cart never sells stock it does not have.");
        assertThat(story.getSiblings()).singleElement().satisfies(s -> {
            assertThat(s.getKey()).isEqualTo("CHK-9");
            assertThat(s.getDescription()).isEqualTo("Adding a product reserves one unit for 15 minutes.");
            assertThat(s.getService()).isEqualTo("checkout-service");
            assertThat(s.getStatusCategory()).isEqualTo("done");
        });
        server.verify();
    }

    @Test
    void anEpicInAnotherProjectComesFromTheLink() {
        expectIssue("REF-10", """
                {"key":"REF-10","fields":{"summary":"Refunds go to store credit","issuetype":{"name":"Story"},
                  "status":{"name":"To Do","statusCategory":{"key":"new"}},"labels":["refund-service","epic-CHK-12"],
                  "issuelinks":[{"outwardIssue":{"key":"CHK-12","fields":{"summary":"Guest checkout","issuetype":{"name":"Epic"}}}}]}}
                """);
        expectComments("REF-10", "{\"comments\":[]}");
        server.expect(requestTo(JIRA + "/rest/api/3/search/jql"))
                .andExpect(content().string(containsString("epic-CHK-12")))
                .andRespond(withSuccess("""
                        {"issues":[{"key":"CHK-13","fields":{"summary":"Guest checkout with just an email",
                          "issuetype":{"name":"Story"},"status":{"name":"To Do","statusCategory":{"key":"new"}},
                          "labels":["checkout-service","epic-CHK-12"]}}]}
                        """, MediaType.APPLICATION_JSON));

        StoryDto story = jira.findStory("REF-10").orElseThrow();

        assertThat(story.getEpicKey()).isEqualTo("CHK-12");
        assertThat(story.getEpicSummary()).isEqualTo("Guest checkout");
        assertThat(story.getPlan()).isNull();
        assertThat(story.getSprintName()).isNull();
        assertThat(story.getSiblings()).extracting(StorySummaryDto::getKey).containsExactly("CHK-13");
    }

    @Test
    void aStoryWithoutAnEpicHasNoSiblings() {
        expectIssue("PAY-12", """
                {"key":"PAY-12","fields":{"summary":"Show payment details","issuetype":{"name":"Story"},
                  "status":{"name":"To Do","statusCategory":{"key":"new"}},"labels":["payment-service"]}}
                """);
        expectComments("PAY-12", "{\"comments\":[]}");

        StoryDto story = jira.findStory("PAY-12").orElseThrow();

        assertThat(story.getEpicKey()).isNull();
        assertThat(story.getSiblings()).isEmpty();
        server.verify();
    }

    @Test
    void unknownKeyIsEmpty() {
        server.expect(requestTo(JIRA + "/rest/api/3/issue/PAY-999?fields=" + FIELDS))
                .andRespond(withStatus(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"errorMessages\":[\"Issue does not exist or you do not have permission to see it.\"]}"));

        assertThat(jira.findStory("PAY-999")).isEqualTo(Optional.empty());
    }

    @Test
    void refusedSignInIsAnError() {
        server.expect(requestTo(JIRA + "/rest/api/3/issue/PAY-7?fields=" + FIELDS))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED).body("Client must be authenticated to access this resource."));

        assertThatThrownBy(() -> jira.findStory("PAY-7"))
                .isInstanceOf(TrackerException.class)
                .hasMessageContaining("HTTP 401")
                .satisfies(e -> assertThat(((TrackerException) e).getStatus()).isEqualTo(401));
    }

    @Test
    void addsACommentAsParagraphs() {
        server.expect(requestTo(JIRA + "/rest/api/3/issue/PAY-12/comment"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.body.type").value("doc"))
                .andExpect(jsonPath("$.body.content[0].content[0].text").value("GateMarshal found a drift."))
                .andExpect(jsonPath("$.body.content[1].content[0].text").value("See the PR."))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        jira.addComment("PAY-12", "GateMarshal found a drift.\n\nSee the PR.");
        server.verify();
    }

    @Test
    void withoutSettingsItIsNotConfigured() {
        JiraClient none = new JiraClient(RestClient.builder(), "", "", "", "customfield_10020");

        assertThat(none.isConfigured()).isFalse();
        assertThat(none.getDescription()).contains("not configured");
        assertThatThrownBy(() -> none.findStory("PAY-7")).isInstanceOf(IllegalStateException.class);
    }
}
