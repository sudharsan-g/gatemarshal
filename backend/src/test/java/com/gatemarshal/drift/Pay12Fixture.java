package com.gatemarshal.drift;

import com.gatemarshal.github.dto.RepoRefDto;

/** The PAY-12 demo result: the contract break and the transaction ID made from the order number. */
public final class Pay12Fixture {

    public static final RepoRefDto REPO = RepoRefDto.builder().owner("sudharsan-g").name("payment-service").installationId(42).build();
    public static final String SHA = "4d867db0000000000000000000000000000000aa";

    public static final String JSON = """
            {"verdict":"drift","summary":"The payment response changes shape, which breaks checkout-service.",
             "story":{"key":"PAY-12","title":"Show payment details on the order confirmation page"},
             "drifts":[
              {"type":"extra","rule_key":"contract.post_payments_returns_status","title":"Payment response format changed, which breaks checkout",
               "story_quote":"POST /payments returns the status","code_ref":{"file":"src/main/java/com/shopflow/payment/PaymentController.java","line_start":20,"line_end":22,"snippet":"return result;"},
               "explanation":"checkout-service still reads a plain status.","confidence":"high"},
              {"type":"changed","title":"Transaction ID is made from the order number",
               "story_quote":"show the transaction ID","code_ref":{"file":"src/main/java/com/shopflow/payment/PaymentResult.java","line_start":9,"line_end":9,"snippet":"\\"txn-\\" + orderId"},
               "explanation":"It is not an ID from the payment.","confidence":"medium"}],
             "matches":[],
             "rules":[
              {"key":"confirmation.transaction_id","statement":"A paid order's transaction ID is txn- plus the order number.","status":"added",
               "story_quote":"show the transaction ID","code_ref":{"file":"src/main/java/com/shopflow/payment/PaymentResult.java","line_start":9,"line_end":9,"snippet":"\\"txn-\\" + orderId"}}]}
            """;

    private Pay12Fixture() {
    }

    public static DriftCheckState state() {
        return DriftCheckState.builder().headSha(SHA).storyKey("PAY-12").checkRunId(9001)
                .checkerDescription("Claude via Claude Code").result(DriftResult.parse(JSON)).build();
    }
}
