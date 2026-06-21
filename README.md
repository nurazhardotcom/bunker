# Bunker

Maritime bunkering automation platform — Ghost Build pipeline for fuel receipt ingestion, survey verification, and BSV-timestamped compliance records.

## Architecture

```
[ Edge Inputs ]                          [ Data Sources ]
WhatsApp / Telegram Mobile                    │
       │                                      ▼
       ▼                            OpenGov SG / Data.gov.sg
[ Ingress / Logic Gate ]                         │
Clojure API Service                              │
       │                                          ▼
       ▼                                [ Verification Engine ]
┌──────────────┴──────────────┐
▼                             ▼
[ State Ledger ]       [ Immutability Layer ]
PostgreSQL Database     BSV Blockchain Timestamps
       │                                   │
       └────────────────┬──────────────────┘
                        ▼
              [ Compliance Output ]
```

### Tech Stack
| Layer | Technology |
|-------|------------|
| **Language** | Clojure |
| **State** | PostgreSQL |
| **Agent** | LLM (Hermes / Claude) |
| **Ledger** | BSV blockchain |
| **Network** | IPv6 |

## Use Case: Maritime Execution Loop

1. **Trigger:** Marine Chief Engineer sends fuel receipt via WhatsApp/Telegram
2. **Ingress:** LLM agent parses natural language → structured JSON
3. **Verification:** Engine validates against live MPA SG / Data.gov.sg parameters
4. **Compliance:** Oil Record Book entry auto-generated
5. **Multi-Party Sign-off:** Crew verifies → MPA Boarding Officer confirms
6. **Notary:** Transaction hash → BSV blockchain (sub-cent fee)

## Why This Works

- **Hin Leong failure mode:** Forged BDN, phantom fuel, $4B fraud — eliminated by cryptographic finality
- **Paper bridge = fraud surface:** MFMs track physical flow but create data air-gap at human transcription; this pipeline closes that gap
- **Zero server overhead:** Serverless Postgres + static edge delivery

## License

AGPLv3 — network copyleft. Open core + private vertical-specific configs.
