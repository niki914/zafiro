# Diagnostics & Usage

English | [中文](TELEMETRY_CN.md)

Zafiro collects anonymous diagnostic and usage data to improve stability and product experience. Events are correlated via a sandbox-local random `install_id` (reset on uninstall or data clear, unbound to hardware or personal identity).

## Collected Data

All collected items are statically defined in the open allowlist contract [`telemetry-contract/contract.yaml`](../telemetry-contract/contract.yaml). Refer to that file for the complete schema:

* **Environment & Device**: OS version, ABI, device tier, and locale/region
* **App Usage**: App launches, foreground activity, and page visit counts
* **AI & Reliability**: Model call outcomes, error categories, and builtin tool usage counts
* **Configuration Overview**: Feature switch states and integer counts of configured items

## Privacy Boundaries

* No personal identity, hardware identifiers (IMEI, Android ID, etc.), or IP addresses
* No conversation content, prompts, memory text, or model outputs
* No user-defined names, URLs, rules, or code contents
* No API keys, tokens, credentials, or installed app lists

## Source Code

* Contract definition: [`telemetry-contract/contract.yaml`](../telemetry-contract/contract.yaml)
* Client implementation: [`business/remote/`](../business/remote/src/main/kotlin/com/niki914/zafiro/business/remote/)
