# Security policy

## Report a vulnerability

**Please don't open a public issue.** Use [GitHub's private form](https://github.com/PintRocket/moneroid/security/advisories/new) instead. Only the maintainer sees it.

Helpful to include: the Moneroid version and build commit (Settings › Info), the phone and Android version, the
steps, and what an attacker gains. **Never send a seed, a private key or a wallet password**, not even of a test
wallet you also use elsewhere.

There is no bug bounty. If you want credit, you get it in the release notes.

## In scope

- Anything that leaks or weakens seeds, keys, passwords or wallet files.
- Any network traffic the user didn't start, or that goes around the proxy.
- Ways out of the isolated wallet process, or into it from another app.
- Wrong amounts, addresses or fees on a confirmation screen.
- A release that can't be rebuilt from its source ([docs/VERIFYING.md](docs/VERIFYING.md)).

[THREAT_MODEL.md](THREAT_MODEL.md) lists the attackers Moneroid defends against, and the risks it accepts.
Bugs in wallet2 or the Monero protocol belong to the
[Monero project's own process](https://github.com/monero-project/meta/blob/master/VULNERABILITY_RESPONSE_PROCESS.md);
if you aren't sure which side a bug is on, report it here.

## Supported versions

Only the newest release gets fixes.
