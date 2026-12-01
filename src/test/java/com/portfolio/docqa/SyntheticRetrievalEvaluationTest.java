package com.portfolio.docqa;

import com.portfolio.docqa.service.DocumentQaService;
import com.portfolio.docqa.web.DocQaDtos;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:docqa_eval_db;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "app.llm.provider=extractive"
})
class SyntheticRetrievalEvaluationTest {

    private static final Logger log = LoggerFactory.getLogger(SyntheticRetrievalEvaluationTest.class);

    @Autowired
    private DocumentQaService service;

    private record EvalCase(String question, String expectedDocTitle, boolean shouldRefuse) {
    }

    @Test
    void measuresRecallAt1RecallAt3MrrAndRefusalAccuracyOnSyntheticBenchmark() {
        // Fictional synthetic corpus (Northwind Cloud Corp handbook)
        service.ingest("Backup & Disaster Recovery Policy", "backup-policy.md",
                "Production PostgreSQL databases run automated full snapshots every night at 02:00 UTC. "
                        + "Snapshots are encrypted with AES-256 and retained for 30 days. "
                        + "Recovery Point Objective (RPO) is 15 minutes and Recovery Time Objective (RTO) is 2 hours.");
        service.ingest("Incident Response Runbook", "incident-runbook.md",
                "Severity 1 (SEV-1) outages require an incident commander to acknowledge within 15 minutes "
                        + "and publish external status updates every 30 minutes until resolved. "
                        + "A blameless postmortem must be completed within 5 business days.");
        service.ingest("Expense Reimbursement Guide", "expenses.md",
                "Meals during approved business travel are reimbursed up to 75 USD per day with itemized receipts. "
                        + "Expense reports must be submitted within 14 calendar days after returning from travel.");
        service.ingest("Maintenance Window Schedule", "maintenance.md",
                "Scheduled platform maintenance happens on Sundays between 03:00 UTC and 05:00 UTC. "
                        + "Customers receive email notifications at least 72 hours before any planned downtime.");
        service.ingest("MFA and Access Control Standard", "mfa-access.md",
                "Multi-factor authentication using FIDO2 hardware keys or TOTP apps is mandatory for all production accounts. "
                        + "Temporary elevated access expires automatically after 4 hours.");
        service.ingest("Paid Time Off Policy", "pto-policy.md",
                "Full-time employees accrue 20 days of paid vacation per calendar year. "
                        + "Requests longer than 5 consecutive business days should be submitted 3 weeks in advance.");

        List<EvalCase> cases = List.of(
                new EvalCase("What are the RPO and RTO targets for production database backups?", "Backup & Disaster Recovery Policy", false),
                new EvalCase("How long are encrypted database snapshots retained?", "Backup & Disaster Recovery Policy", false),
                new EvalCase("Within how many minutes must a SEV-1 incident be acknowledged?", "Incident Response Runbook", false),
                new EvalCase("What is the daily meal reimbursement limit for business travel?", "Expense Reimbursement Guide", false),
                new EvalCase("When is the scheduled platform maintenance window?", "Maintenance Window Schedule", false),
                new EvalCase("After how many hours does temporary elevated production access expire?", "MFA and Access Control Standard", false),
                new EvalCase("How many days of paid vacation do full-time employees accrue per year?", "Paid Time Off Policy", false),
                // Ungrounded / out-of-scope questions that must be refused
                new EvalCase("What is the recipe for chocolate sourdough cake?", null, true),
                new EvalCase("Who won the 1998 basketball championship finals?", null, true),
                new EvalCase("How deep is the Mariana Trench in kilometers?", null, true)
        );

        int answerable = 0;
        int hitAt1 = 0;
        int hitAt3 = 0;
        int falseRefusals = 0;
        double reciprocalRankSum = 0.0;

        int ungrounded = 0;
        int correctRefusals = 0;

        for (EvalCase ec : cases) {
            DocQaDtos.AskResponse response = service.ask(ec.question(), 3, null);
            if (ec.shouldRefuse()) {
                ungrounded++;
                if (!response.answered()) {
                    correctRefusals++;
                }
            } else {
                answerable++;
                if (!response.answered()) {
                    falseRefusals++;
                    continue;
                }
                List<String> titles = response.citations().stream()
                        .map(DocQaDtos.CitationResponse::documentTitle)
                        .toList();
                int rank = titles.indexOf(ec.expectedDocTitle());
                if (rank == 0) {
                    hitAt1++;
                }
                if (rank >= 0 && rank < 3) {
                    hitAt3++;
                    reciprocalRankSum += 1.0 / (rank + 1);
                }
            }
        }

        double recallAt1 = (double) hitAt1 / answerable;
        double recallAt3 = (double) hitAt3 / answerable;
        double mrr = reciprocalRankSum / answerable;
        double refusalAccuracy = (double) correctRefusals / ungrounded;
        double falseRefusalRate = (double) falseRefusals / answerable;

        log.info("SYNTHETIC EVAL METRICS -> answerable={}, ungrounded={}, Recall@1={}, Recall@3={}, MRR={}, RefusalAccuracy={}, FalseRefusalRate={}",
                answerable, ungrounded,
                String.format("%.3f", recallAt1),
                String.format("%.3f", recallAt3),
                String.format("%.3f", mrr),
                String.format("%.3f", refusalAccuracy),
                String.format("%.3f", falseRefusalRate));

        assertThat(recallAt1).isGreaterThanOrEqualTo(0.85);
        assertThat(recallAt3).isGreaterThanOrEqualTo(0.95);
        assertThat(mrr).isGreaterThanOrEqualTo(0.90);
        assertThat(refusalAccuracy).isEqualTo(1.0);
        assertThat(falseRefusalRate).isEqualTo(0.0);
    }
}
