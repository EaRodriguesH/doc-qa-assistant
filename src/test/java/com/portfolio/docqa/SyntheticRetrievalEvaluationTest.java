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
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Fair retrieval benchmark comparing baseline TF-IDF against Hybrid BM25:
 * 1. Calibrates each strategy's threshold independently on a dedicated calibration corpus (5 docs, 12 queries).
 * 2. Evaluates both strategies on a separate held-out corpus (10 docs in 5 confusable pairs, 30 queries:
 *    14 answerable with paraphrases + 16 plausible out-of-scope corporate queries).
 * 3. Logs a threshold sweep curve for both strategies so conclusions rest on apples-to-apples numbers.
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
            double threshold,
            int answerable,
            int ungrounded,
            double recallAt1,
            double recallAt3,
            double mrr,
            double refusalAccuracy,
            double falseRefusalRate
    ) {
        double harmonicMean() {
            double denom = recallAt1 + refusalAccuracy;
            return denom == 0.0 ? 0.0 : (2.0 * recallAt1 * refusalAccuracy) / denom;
        }
    }

    @BeforeEach
    void cleanDb() {
        chunkRepository.deleteAll();
        documentRepository.deleteAll();
    }

    @Test
    void calibratesThresholdsOnCalibrationSetAndEvaluatesFairlyOnExpandedHeldOutSet() {
        // --- STEP 1: CALIBRATION CORPUS (5 docs, 12 queries: 6 answerable + 6 plausible OOS) ---
        service.ingest("Calibration Backup Policy", "cal-backup.md",
                "Nightly database snapshots run at 02:00 UTC and are retained for 30 days with AES-256 encryption.");
        service.ingest("Calibration Travel Policy", "cal-travel.md",
                "Domestic business travel meals are reimbursed up to 75 USD per day with itemized receipts.");
        service.ingest("Calibration MFA Standard", "cal-mfa.md",
                "FIDO2 hardware security keys are mandatory for production SSH access and temporary sessions expire after 4 hours.");
        service.ingest("Calibration Patch SLA", "cal-patch.md",
                "Critical CVE security patches on internet-facing servers must be deployed within 48 hours of advisory release.");
        service.ingest("Calibration Onboarding Checklist", "cal-onboard.md",
                "New hires complete security awareness training within their first 10 business days and receive laptop encryption keys.");

        List<EvalCase> calibrationCases = List.of(
                new EvalCase("How long are nightly database snapshots retained?", "Calibration Backup Policy", false),
                new EvalCase("What is the daily meal allowance for domestic travel?", "Calibration Travel Policy", false),
                new EvalCase("How many hours until temporary production SSH sessions expire?", "Calibration MFA Standard", false),
                new EvalCase("Within how many hours must critical CVE patches be deployed?", "Calibration Patch SLA", false),
                new EvalCase("When must new hires finish security awareness training?", "Calibration Onboarding Checklist", false),
                new EvalCase("Which encryption algorithm protects nightly database snapshots?", "Calibration Backup Policy", false),
                // 6 plausible OOS calibration queries
                new EvalCase("How do I expense a monthly gym membership?", null, true),
                new EvalCase("What is the annual bonus payout schedule for engineers?", null, true),
                new EvalCase("Can employees bring dogs into the office building?", null, true),
                new EvalCase("How do I request a corporate credit card limit increase?", null, true),
                new EvalCase("What is the dental insurance deductible for dependents?", null, true),
                new EvalCase("Who approves international first-class flight upgrades?", null, true)
        );

        EvalMetrics bestTfidfCal = calibrate("tfidf", calibrationCases);
        EvalMetrics bestHybridCal = calibrate("hybrid", calibrationCases);

        log.info("CALIBRATION BEST (tfidf  @ {}) -> R@1={}, R@3={}, MRR={}, RefusalAcc={}, FalseRefusal={}, HMean={}",
                fmt2(bestTfidfCal.threshold()), fmt(bestTfidfCal.recallAt1()), fmt(bestTfidfCal.recallAt3()),
                fmt(bestTfidfCal.mrr()), fmt(bestTfidfCal.refusalAccuracy()), fmt(bestTfidfCal.falseRefusalRate()),
                fmt(bestTfidfCal.harmonicMean()));
        log.info("CALIBRATION BEST (hybrid @ {}) -> R@1={}, R@3={}, MRR={}, RefusalAcc={}, FalseRefusal={}, HMean={}",
                fmt2(bestHybridCal.threshold()), fmt(bestHybridCal.recallAt1()), fmt(bestHybridCal.recallAt3()),
                fmt(bestHybridCal.mrr()), fmt(bestHybridCal.refusalAccuracy()), fmt(bestHybridCal.falseRefusalRate()),
                fmt(bestHybridCal.harmonicMean()));

        // --- STEP 2: SEPARATE HELD-OUT CORPUS (10 docs in 5 confusable pairs, 30 queries: 14 answerable + 16 OOS) ---
        cleanDb();
        ingestHeldOutCorpus();
        List<EvalCase> heldOutCases = heldOutQueries();

        EvalMetrics tfidfHeldOut = evaluate("tfidf", bestTfidfCal.threshold(), heldOutCases);
        EvalMetrics hybridHeldOut = evaluate("hybrid", bestHybridCal.threshold(), heldOutCases);

        log.info("HELD-OUT (calibrated tfidf  @ {}) -> R@1={}, R@3={}, MRR={}, RefusalAcc={}, FalseRefusal={}, HMean={}",
                fmt2(tfidfHeldOut.threshold()), fmt(tfidfHeldOut.recallAt1()), fmt(tfidfHeldOut.recallAt3()),
                fmt(tfidfHeldOut.mrr()), fmt(tfidfHeldOut.refusalAccuracy()), fmt(tfidfHeldOut.falseRefusalRate()),
                fmt(tfidfHeldOut.harmonicMean()));
        log.info("HELD-OUT (calibrated hybrid @ {}) -> R@1={}, R@3={}, MRR={}, RefusalAcc={}, FalseRefusal={}, HMean={}",
                fmt2(hybridHeldOut.threshold()), fmt(hybridHeldOut.recallAt1()), fmt(hybridHeldOut.recallAt3()),
                fmt(hybridHeldOut.mrr()), fmt(hybridHeldOut.refusalAccuracy()), fmt(hybridHeldOut.falseRefusalRate()),
                fmt(hybridHeldOut.harmonicMean()));

        // --- STEP 3: THRESHOLD SWEEP CURVE ON HELD-OUT FOR TRANSPARENT COMPARISON ---
        double[] sweep = {0.14, 0.17, 0.20, 0.24, 0.28};
        for (double th : sweep) {
            EvalMetrics t = evaluate("tfidf", th, heldOutCases);
            EvalMetrics h = evaluate("hybrid", th, heldOutCases);
            log.info("SWEEP @ {} | tfidf:  R@1={} R@3={} RefAcc={} FalseRef={} | hybrid: R@1={} R@3={} RefAcc={} FalseRef={}",
                    fmt2(th),
                    fmt(t.recallAt1()), fmt(t.recallAt3()), fmt(t.refusalAccuracy()), fmt(t.falseRefusalRate()),
                    fmt(h.recallAt1()), fmt(h.recallAt3()), fmt(h.refusalAccuracy()), fmt(h.falseRefusalRate()));
        }

        // Regression guardrails on calibrated held-out metrics (30 queries: 14 answerable + 16 OOS)
        assertThat(heldOutCases.stream().filter(EvalCase::shouldRefuse).count()).isGreaterThanOrEqualTo(15);
        assertThat(tfidfHeldOut.recallAt3()).isGreaterThanOrEqualTo(0.60);
        assertThat(hybridHeldOut.recallAt3()).isGreaterThanOrEqualTo(0.75);
        assertThat(tfidfHeldOut.refusalAccuracy()).isGreaterThanOrEqualTo(0.70);
        assertThat(hybridHeldOut.refusalAccuracy()).isGreaterThanOrEqualTo(0.85);
        assertThat(hybridHeldOut.harmonicMean()).isGreaterThan(tfidfHeldOut.harmonicMean());
    }

    private EvalMetrics calibrate(String strategy, List<EvalCase> cases) {
        double bestHMean = -1.0;
        java.util.List<EvalMetrics> all = new java.util.ArrayList<>();
        for (int step = 8; step <= 40; step += 2) {
            double th = step / 100.0;
            EvalMetrics m = evaluate(strategy, th, cases);
            all.add(m);
            if (m.harmonicMean() > bestHMean) {
                bestHMean = m.harmonicMean();
            }
        }
        final double target = bestHMean;
        List<EvalMetrics> tied = all.stream()
                .filter(m -> Math.abs(m.harmonicMean() - target) <= 1e-9)
                .toList();
        // Pick the midpoint of the optimal plateau (maximum margin between answerable and OOS)
        return tied.get(tied.size() / 2);
    }

    private void ingestHeldOutCorpus() {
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
    }

    private List<EvalCase> heldOutQueries() {
        return List.of(
                // 14 answerable queries (paraphrases & confusable pairs)
                new EvalCase("What is the maximum acceptable downtime and data loss target for production databases?", "Production Database Backup Standard", false),
                new EvalCase("How many days are workstation home folder snapshots kept for self-restore?", "Employee Laptop Backup Guidelines", false),
                new EvalCase("How often do corporate laptops sync files to cloud backup?", "Employee Laptop Backup Guidelines", false),
                new EvalCase("What is the daily cap for food expenses while on a work trip?", "Domestic Business Travel Reimbursement", false),
                new EvalCase("How much money do newly hired remote workers get for a desk or ergonomic chair?", "Home Office Equipment Stipend", false),
                new EvalCase("Within how many days must invoices for ergonomic monitors be submitted?", "Home Office Equipment Stipend", false),
                new EvalCase("After how many hours do temporary elevated production roles expire?", "Production Privileged Access Control", false),
                new EvalCase("Can an external guest walk unescorted inside headquarters without a host?", "Office Visitor & Contractor Badge Policy", false),
                new EvalCase("What must contractors sign at reception before receiving a temporary badge?", "Office Visitor & Contractor Badge Policy", false),
                new EvalCase("How frequently must status page updates be published during a critical outage?", "SEV-1 & SEV-2 Incident Response Runbook", false),
                new EvalCase("How many days after restoring service is a blameless postmortem due?", "SEV-1 & SEV-2 Incident Response Runbook", false),
                new EvalCase("How much advance notice do clients get before scheduled Sunday upgrades?", "Planned Maintenance Window Policy", false),
                new EvalCase("How many unused annual vacation days can roll over into the following year?", "Annual Paid Vacation Policy", false),
                new EvalCase("How many weeks of paid time off are granted after adoption or birth?", "Medical and Parental Leave Policy", false),

                // 16 plausible out-of-scope corporate queries
                new EvalCase("What is the monthly commuter transit pass reimbursement amount?", null, true),
                new EvalCase("Does the company reimburse English language courses or MBA tuition?", null, true),
                new EvalCase("What is the BYOD policy for installing corporate email on personal phones?", null, true),
                new EvalCase("Who approves weekend overtime compensation for hourly contractors?", null, true),
                new EvalCase("What is the storage quota per employee on corporate Google Drive?", null, true),
                new EvalCase("How do I configure the WireGuard VPN client on Ubuntu Linux?", null, true),
                new EvalCase("How much is the monthly parking garage subsidy at headquarters?", null, true),
                new EvalCase("What is the childcare reimbursement allowance for working parents?", null, true),
                new EvalCase("When are annual performance bonuses paid out to engineering staff?", null, true),
                new EvalCase("Does the company offer payroll salary advance loans?", null, true),
                new EvalCase("Are pets allowed inside the main headquarters office?", null, true),
                new EvalCase("Which provider handles international business travel medical insurance?", null, true),
                new EvalCase("After how many years of tenure do employees qualify for paid sabbatical leave?", null, true),
                new EvalCase("What is the annual orthodontic coverage limit under the dental plan?", null, true),
                new EvalCase("Can engineers expense personal IDE licenses or software subscriptions?", null, true),
                new EvalCase("What is the corporate wellness discount for local fitness gyms?", null, true)
        );
    }

    private EvalMetrics evaluate(String strategy, double threshold, List<EvalCase> cases) {
        int answerable = 0;
        int hitAt1 = 0;
        int hitAt3 = 0;
        int falseRefusals = 0;
        double rrSum = 0.0;

        int ungrounded = 0;
        int correctRefusals = 0;

        for (EvalCase ec : cases) {
            DocQaDtos.AskResponse response = service.ask(ec.question(), 3, threshold, strategy);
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
                    rrSum += 1.0 / (rank + 1);
                }
            }
        }

        return new EvalMetrics(
                strategy,
                threshold,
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
        return String.format(Locale.ROOT, "%.3f", v);
    }

    private String fmt2(double v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }
}
