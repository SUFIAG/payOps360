# PayOps360 — To Do Later

Last updated: 2026-12-11

## 1. Non-code work (go-live blockers)

- [ ] AWS deployment (apply Terraform, ECS/RDS/Secrets Manager, WAF and SIEM running).
- [ ] External (independent) penetration test.
- [ ] SOC 2 (Type I first, then Type II audit window).
- [ ] Provider and bank contracts.
- [ ] Disaster-recovery drill (use `scripts/aws/dr-drill.sh` and `docs/DR-PLAN.md`).
- [ ] Licensed PEP data feed (the adapter exists; `pep-url` is off by default).
- [ ] ZATCA Phase 2 onboarding: OTP from FATOORA, then sandbox, simulation, production (code is built).
- [ ] Bank H2H agreement and UAT test with the partner bank; Tap merchant account.
- [ ] goAML registration with SAFIU (reporting entity ID, web service access).
- [ ] Native-speaker Arabic review of all screens.
- [ ] External accessibility (WCAG 2.1 AA) audit.
- [ ] Run the Phase 5, 6 and 7 deployment steps in `docs/PayOps360-Deployment-Steps.html`.

## 2. Code gaps found in the 2026-12-11 review

These are code, not paperwork. The review doc says "code complete" against the BRD, but these are needed for a Saudi go-live.

- [x] (done 2026-12-11: Tap Payments connector, GCC-wide; more acquirers plug into `ConnectorType`) **Local payment rails.** Only Stripe and Checkout.com connectors exist (`ConnectorType`). Add at least one Saudi acquirer/aggregator (for example HyperPay, Moyasar, Tap or PayTabs) covering mada, Apple Pay and STC Pay.
- [x] (done 2026-12-11: bank H2H rail, pain.001 out / pain.002 in, S3+Transfer Family SFTP or folder) **Real payout gateway.** Only `SimulatedPayoutGateway` exists; payouts end as a pain.001 file. Add a bank host-to-host or SFTP adapter (SARIE via the partner bank).
- [x] (code done 2026-12-11; tested against a local stub only, needs a FATOORA sandbox run) **ZATCA Phase 2 (Fatoora integration).** Invoicing has Phase 1 QR only. Phase 2 needs UBL 2.1 XML, CSID onboarding, cryptographic stamp, invoice hash chain, and clearance/reporting API calls.
- [x] (done 2026-12-11: goAML XML, readiness check, HTTPS submission or manual upload) **STR filing.** AML STRs are exported (CSV/XML) for the MLRO but not submitted. Add goAML-format export and, if the FIU allows, direct submission.
- [x] (done 2026-12-11: `pok_` API keys, signed webhooks with retries) **Merchant-facing API.** No tenant API keys and no outbound webhooks to merchants. Add API key auth (hashed, scoped, rotatable) and signed outbound webhook subscriptions with retries.
- [ ] Rerun the full Playwright suite after every change above.

## 3. Embedded (local) AI

Current state: AI goes through `GenerativeAiPort`. The only real adapter is `ClaudeGenerativeAiAdapter` (Anthropic API, needs `ANTHROPIC_API_KEY`). Without a key, `DisabledGenerativeAiAdapter` is used and features fall back to deterministic engines (risk engine, anomaly detector, forecaster, failure knowledge base, routing advisor). AI today only explains and drafts (copilot, investigation, postmortem, reconciliation explain, smart search, briefing). It does not act on workflows.

Plan:

- [ ] **Local LLM adapter.** Add `LocalGenerativeAiAdapter` that calls an OpenAI-compatible endpoint (Ollama, vLLM or llama.cpp server) running inside the deployment. Config: `payops.ai.provider = claude | local | disabled`, `payops.ai.local-url`, `payops.ai.local-model`. No data leaves the customer environment (good for PDPL/SAMA).
- [ ] **Model choice.** Start with an open-weights instruct model that supports tool calling and Arabic (for example Qwen 2.5/3 7B–14B instruct, quantized). Do not train from scratch. Fine-tune (LoRA) later only if evaluation shows a need, using anonymized PayOps360 data.
- [ ] **Small trained models for classification.** For high-volume decisions, train small classic models (gradient boosting) on tenant data instead of using an LLM: fraud score, reconciliation match suggestion, failure category. Serve them in-process (ONNX Runtime for Java). These are fast, explainable and cheap.
- [ ] **AI agents for manual workflows (human-in-the-loop).** For each workflow, the agent proposes an action with reasons and evidence; a rule-based backend validator checks it; a user approves or rejects. Auto-approve only below tenant-set thresholds.
  - Reconciliation exceptions: suggest match or resolution reason.
  - Disputes/chargebacks: draft evidence pack and response.
  - AML alerts: triage, propose close or escalate, draft STR narrative.
  - KYC EDD reviews: summarize documents and risk, propose decision (four-eyes stays).
  - Fraud review queue: propose release or block.
  - Payout batch review: flag anomalies before approval.
  - Incident: draft root cause and postmortem (exists; add action proposals).
- [ ] **Verification rules.** AI never moves money or closes a regulated case alone. Every AI proposal is stored with model, prompt version, inputs and outcome, and written to the HMAC audit chain. Show "AI suggested / user approved" in the UI. Track acceptance rate per workflow.
- [ ] **Evaluation set.** Build a labelled test set per workflow and block model changes that lower accuracy.
- [ ] **Hardware sizing.** A 7B–14B quantized model needs a GPU instance (for example AWS g5/g6) or a strong CPU node; add it to Terraform as an optional service.
