# HealthDiary Constructor v118 — Medical methodology toolkit

## Implemented in the constructor

1. **Methodology profile** in the right property panel. It stores the selected instrument code/name, version, language, source, completion mode, purpose, rights status and protocol notes in `surveyMeta.methodology`.
2. **20 methodology profiles**: ACQ, AQLQ, STARR-15, ECRHS, MMSE, MoCA, FAB, VAS, DN4, FSS, MAS, ICIQ-UI SF, OAB-q, N-QoL, Eckardt Symptom Score, NEQOL, EQ-5D, FINDRISC, SF-36 and HADS.
3. **Subscale scaffolding**: the profile can create named subscales in the existing scoring configuration. The author still needs to assign the actual questions to each subscale and verify the official scoring guide.
4. **VAS presentation** for scale questions: range, step, and configurable endpoint labels. Choosing VAS converts a default 1–10 range to 0–10 when appropriate.
5. **Mean score mode**: calculates the mean question contribution across answered questions; unanswered items are excluded from the denominator. Subscale aggregation remains based on the existing subscale logic and must be configured/verified per instrument.

## Not implemented automatically

- No official test text, protected illustrations or stimuli are included.
- Methodology profiles are configuration aids, not certified or validated implementations.
- Clinical scoring algorithms, reverse-coding rules, missing-data rules, domain transformations and cutoffs must be checked against the exact licensed/validated version before use.
- The existing constructor persists through browser `localStorage`; this release does not add a backend or database API.
- A selected “rights status” is descriptive metadata and does not enforce licensing or publication restrictions.

## Verification

- `node --check` выполнен для каждого `js/*.js` файла.
- `node --check js/router.js`
- CSS brace balance check
- ZIP integrity check

Browser-based visual and clinical validation have not been performed.
