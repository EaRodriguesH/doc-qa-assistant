package com.portfolio.docqa;

import com.portfolio.docqa.repository.DocumentChunkRepository;
import com.portfolio.docqa.repository.DocumentRepository;
import com.portfolio.docqa.service.DocumentQaService;
import com.portfolio.docqa.web.DocQaDtos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Separates a small calibration set from a harder held-out benchmark containing:
 * - confusable document pairs (e.g., production vs laptop backup, travel vs home-office reimbursement,
 *   engineering vs visitor access, SEV-1 outages vs scheduled maintenance, vacation vs parental leave)
 * - paraphrased questions with reduced literal word overlap
 * - plausible out-of-scope corporate questions sharing domain vocabulary ("policy", "reimbursement", "access")
 */
@SpringBootTest
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:docqa_eval_db;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "app.llm.provider=extractive"
})
class SyntheticRetrievalEvaluationTest {

    private static final Logger log = LoggerFactory.getLogger(SyntheticRetrievalEvaluationTest.class);

    @Autowired
    private DocumentQaService service;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private DocumentChunkRepository chunkRepository;

    private record EvalCase(String question, String expectedDocTitle, boolean shouldRefuse) {
    }

    private record EvalMetrics(
            String strategy,
            int answerable,
            int ungrounded,
            double recallAt1,
            double recallAt3,
            double mrr,
            double refusalAccuracy,
            double falseRefusalRate
    ) {
    }

    @BeforeEach
    void cleanDb() {
        chunkRepository.deleteAll();
        documentRepository.deleteAll();
    }

    @Test
    void calibrationSetSanityCheck() {
        service.ingest("Calibration Backup Guide", "cal-backup.md",
                "Database snapshots run nightly at 02:00 UTC and are kept for 30 days with AES-256 encryption.");
        service.ingest("Calibration Travel Guide", "cal-travel.md",
                "Domestic business travel meals are reimbursed up to 75 USD per day with itemized receipts.");
        service.ingest("Calibration MFA Guide", "cal-mfa.md",
                "FIDO2 hardware security keys are mandatory for production SSH access and expire after 4 hours.");

        List<EvalCase> calibration = List.of(
                new EvalCase("How long are database snapshots kept?", "Calibration Backup Guide", false),
                new EvalCase("What is the daily meal limit for domestic business travel?", "Calibration Travel Guide", false),
                new EvalCase("How long does production SSH access last?", "Calibration MFA Guide", false),
                new EvalCase("How do I expense a gym membership?", null, true)
        );

        EvalMetrics hybrid = evaluate("hybrid", calibration);
        log.info("CALIBRATION (hybrid) -> Recall@1={}, Recall@3={}, MRR={}, RefusalAcc={}, FalseRefusal={}",
                fmt(hybrid.recallAt1()), fmt(hybrid.recallAt3()), fmt(hybrid.mrr()),
                fmt(hybrid.refusalAccuracy()), fmt(hybrid.falseRefusalRate()));

        assertThat(hybrid.recallAt3()).isGreaterThanOrEqualTo(0.95);
        assertThat(hybrid.refusalAccuracy()).isEqualTo(1.0);
    }

    @Test
    void heldOutHardBenchmarkComparesBaselineTfIdfAgainstHybridBm25() {
        // 10 fictional documents arranged in 5 confusable pairs (Northwind Cloud Corp)
        service.ingest("Production Database Backup Standard", "prod-backup.md",
                "Production PostgreSQL clusters execute automated full snapshots every night at 02:00 UTC and WAL archiving every 5 minutes. "
                        + "Encrypted backups remain in cold object storage for 30 days. Recovery Point Objective (RPO) is 15 minutes and Recovery Time Objective (RTO) is 2 hours.");
        service.ingest("Employee Laptop Backup Guidelines", "laptop-backup.md",
                "Corporate laptops synchronize home folders automatically every 6 hours to endpoint cloud backup. "
                        + "Workstation snapshots are retained for 14 days and users can self-restore deleted documents through the desktop agent.");

        service.ingest("Domestic Business Travel Reimbursement", "travel-reimbursement.md",
                "Employees traveling for approved client meetings may claim up to 75 USD per day for meals and 40 USD for ground transit. "
                        + "Itemized receipts must be uploaded to the finance portal within 14 calendar days of returning.");
        service.ingest("Home Office Equipment Stipend", "home-office-stipend.md",
                "New full-time remote staff receive a one-time 600 USD stipend for ergonomic chairs, monitors, or desks. "
                        + "Equipment purchases require manager pre-approval and invoices submitted within 30 days of purchase.");

        service.ingest("Production Privileged Access Control", "prod-access.md",
                "Engineers requesting production console access must authenticate with FIDO2 hardware keys and open a change ticket. "
                        + "Just-in-time elevated roles expire automatically after 4 hours and every command is logged.");
        service.ingest("Office Visitor & Contractor Badge Policy", "visitor-badge.md",
                "External guests and contractors visiting headquarters must sign an NDA at reception and wear a temporary printed badge. "
                        + "Visitors must remain escorted by an employee host at all times and return badges before leaving.");

        service.ingest("SEV-1 & SEV-2 Incident Response Runbook", "incident-runbook.md",
                "Critical SEV-1 outages require the on-call commander to acknowledge within 15 minutes and post status page updates every 30 minutes. "
                        + "A blameless postmortem report is due within 5 business days after service restoration.");
        service.ingest("Planned Maintenance Window Policy", "maintenance-window.md",
                "Routine infrastructure upgrades take place on Sundays between 03:00 UTC and 05:00 UTC. "
                        + "Customers receive advance email notice at least 72 hours before any scheduled downtime.");

        service.ingest("Annual Paid Vacation Policy", "vacation-policy.md",
                "Full-time staff accrue 20 days of paid annual vacation per calendar year, carrying over at most 5 unused days into the next year. "
                        + "Absences longer than 5 consecutive workdays should be requested 3 weeks ahead.");
        service.ingest("Medical and Parental Leave Policy", "medical-parental-leave.md",
                "Eligible employees receive 16 weeks of fully paid parental leave following birth or adoption. "
                        + "Short-term medical leave beyond 3 consecutive workdays requires a physician note submitted to People Operations.");

        // 20 held-out queries: 14 answerable (including paraphrases & confusable pairs) + 6 plausible out-of-scope
        List<EvalCase> heldOut = List.of(
                // Pair 1: Prod DB backup vs Laptop backup
                new EvalCase("What is the maximum acceptable downtime and data loss target for production databases?", "Production Database Backup Standard", false),
                new EvalCase("How many days are workstation home folder snapshots kept for self-restore?", "Employee Laptop Backup Guidelines", false),
                new EvalCase("How often do corporate laptops sync files to cloud backup?", "Employee Laptop Backup Guidelines", false),
                // Pair 2: Travel vs Home office
                new EvalCase("What is the daily cap for food expenses while on a work trip?", "Domestic Business Travel Reimbursement", false),
                new EvalCase("How much money do newly hired remote workers get for a desk or ergonomic chair?", "Home Office Equipment Stipend", false),
                new EvalCase("Within how many days must invoices for ergonomic monitors be submitted?", "Home Office Equipment Stipend", false),
                // Pair 3: Prod access vs Visitor badge
                new EvalCase("After how many hours do temporary elevated production roles expire?", "Production Privileged Access Control", false),
                new EvalCase("Can an external guest walk unescorted inside headquarters without a host?", "Office Visitor & Contractor Badge Policy", false),
                new EvalCase("What must contractors sign at reception before receiving a temporary badge?", "Office Visitor & Contractor Badge Policy", false),
                // Pair 4: SEV-1 vs Planned maintenance
                new EvalCase("How frequently must status page updates be published during a critical outage?", "SEV-1 & SEV-2 Incident Response Runbook", false),
                new EvalCase("How many days after restoring service is a blameless postmortem due?", "SEV-1 & SEV-2 Incident Response Runbook", false),
                new EvalCase("How much advance notice do clients get before scheduled Sunday upgrades?", "Planned Maintenance Window Policy", false),
                // Pair 5: Vacation vs Medical/Parental
                new EvalCase("How many unused annual vacation days can roll over into the following year?", "Annual Paid Vacation Policy", false),
                new EvalCase("How many weeks of paid time off are granted after adoption or birth?", "Medical and Parental Leave Policy", false),

                // 6 plausible out-of-scope corporate queries (harder than trivia because they share corporate vocabulary)
                new EvalCase("What is the monthly commuter transit pass reimbursement amount?", null, true),
                new EvalCase("Does the company reimburse English language courses or MBA tuition?", null, true),
                new EvalCase("What is the BYOD policy for installing corporate email on personal phones?", null, true),
                new EvalCase("Who approves weekend overtime compensation for hourly contractors?", null, true),
                new EvalCase("What is the storage quota per employee on corporate Google Drive?", null, true),
                new EvalCase("How do I configure the WireGuard VPN client on Ubuntu Linux?", null, true)
        );

        EvalMetrics tfidf = evaluate("tfidf", heldOut);
        EvalMetrics hybrid = evaluate("hybrid", heldOut);

        log.info("HELD-OUT BENCHMARK (baseline tfidf)  -> Recall@1={}, Recall@3={}, MRR={}, RefusalAcc={}, FalseRefusal={}",
                fmt(tfidf.recallAt1()), fmt(tfidf.recallAt3()), fmt(tfidf.mrr()),
                fmt(tfidf.refusalAccuracy()), fmt(tfidf.falseRefusalRate()));
        log.info("HELD-OUT BENCHMARK (improved hybrid) -> Recall@1={}, Recall@3={}, MRR={}, RefusalAcc={}, FalseRefusal={}",
                fmt(hybrid.recallAt1()), fmt(hybrid.recallAt3()), fmt(hybrid.mrr()),
                fmt(hybrid.refusalAccuracy()), fmt(hybrid.falseRefusalRate()));

        // Guardrails: hybrid should maintain strong retrieval quality and beat or match baseline refusal discipline
        assertThat(hybrid.recallAt3()).isGreaterThanOrEqualTo(0.70);
        assertThat(hybrid.mrr()).isGreaterThanOrEqualTo(0.65);
        assertThat(hybrid.refusalAccuracy()).isGreaterThanOrEqualTo(tfidf.refusalAccuracy());
    }

    private EvalMetrics evaluate(String strategy, List<EvalCase> cases) {
        int answerable = 0;
        int hitAt1 = 0;
        int hitAt3 = 0;
        int falseRefusals = 0;
        double rrSum = 0.0;

        int ungrounded = 0;
        int correctRefusals = 0;

        for (EvalCase ec : cases) {
            DocQaDtos.AskResponse response = service.ask(ec.question(), 3, null, strategy);
            if (ec.shouldRefuse()) {
                ungrounded++;
                if (!response.answered()) {
                    correctRefusals++;
                } else {
                    log.debug("[{}] FALSE POSITIVE on OOS query '{}' -> cited {}",
                            strategy, ec.question(),
                            response.citations().isEmpty() ? "none" : response.citations().get(0).documentTitle()
                                    + " (" + response.citations().get(0).score() + ")");
                }
            } else {
                answerable++;
                if (!response.answered()) {
                    falseRefusals++;
                    log.debug("[{}] FALSE REFUSAL on answerable query '{}'", strategy, ec.question());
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
                    rrSum += 1.0 / (rank + 1);
                } else {
                    log.debug("[{}] MISS on '{}' (expected '{}', got {})", strategy, ec.question(), ec.expectedDocTitle(), titles);
                }
            }
        }

        return new EvalMetrics(
                strategy,
                answerable,
                ungrounded,
                (double) hitAt1 / answerable,
                (double) hitAt3 / answerable,
                rrSum / answerable,
                (double) correctRefusals / ungrounded,
                (double) falseRefusals / answerable
        );
    }

    private String fmt(double v) {
        return String.format(java.util.Locale.ROOT, "%.3f", v);
    }
}
