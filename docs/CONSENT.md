# Network consent

Implemented in `network/src/main/java/com/moneroid/network/NodeGateway.kt`, tested in `NodeGatewayTest`.

## Rules

1. **Tapping a saved node in Settings › Node is the consent.** There is no other prompt.
2. **It lasts one unlocked session.** After a restart, lock, exit, auto-lock or the wallet process dying, the app
   is offline until the user taps a node again. Nothing about consent is stored.
3. **Editing ends it.** Changing the connected node's address, port, login or transport, deleting it, or changing
   the proxy disconnects it.
4. **The gateway enforces it.** A tap creates one grant for exactly that node. Requests from wallet2 name no host,
   so they can only go to the granted node. With a proxy set every node goes through it, with no clearnet fallback.
   A node marked "Only connect through the proxy", and every `.onion` node, never connects without one. Plain HTTP
   is refused except to `.onion` (`NodeTarget`, `network_security_config.xml`).

## Gateway state

```
             connect(node)  (the user's tap)
  Offline ─────────────────────────────────► Online(node)
     ▲                                          │   connect(other node): ends this
     │                                          │   grant first, then grants the other
     └──────── goOffline() ─────────────────────┘
       Go offline now, lock, exit, editing the node or proxy:
       epoch++, grant dropped, every connection closed,
       every response stream fails (the wallet sees a truncated body)
```

## Per request

```
  rpc(request)
     │  no grant ─────────────────────────────────► Offline (nothing sent)
     ▼
  record ConsentRecord(id, grant, endpoint, purpose)
     ▼
  Transport.execute(request, grant, record, stillAllowed)
     │  stillAllowed() false right before connecting ─► Offline (nothing sent)
     ▼
  HTTP exchange with the granted node; checked again after the headers arrive
```

## What makes requests

All go through the same grant; without one they fail and nothing is sent.

| Action | Request |
|---|---|
| Sync | Blocks, pool, height. |
| Showing the history | The node's time (`get_info`, cached), only if an incoming transfer has a time-based unlock time. Offline, wallet2 uses the phone's clock. |
| "Send →" | Decoy outputs and the fee. |
| Confirming a send, or submitting a signed file or a fully signed multisig set | Relays the transaction. |
| Creating a payment or spend proof, checking any proof or transaction key | Fetches the transaction: the node learns its ID. |
| Importing key images | Asks which are spent (`is_key_image_spent`): the node learns which outputs are the user's. Trusted nodes only. |

No requests: reserve proofs, showing a transaction key, signing and verifying messages and files, exporting outputs,
creating files for offline signing, everything on the offline phone, the multisig key exchange and sync info.

## Invariants (each covered by a test in `NodeGatewayTest`)

1. The app starts offline, and nothing reaches the transport before a tap
   (`startsOfflineAndNothingLeavesBeforeATap`).
2. Every transport call carries its own recorded `ConsentRecord` for the current grant's node
   (`requestsGoOnlyToTheTappedNodeEachWithItsOwnRecord`).
3. Go offline ends the grant, and nothing reconnects by itself (`goOfflineEndsTheGrantAndNothingReconnects`).
4. A request that started before the kill switch never opens a socket
   (`killSwitchDuringARequestStopsItBeforeTheSocket`).
5. Tapping another node ends requests started under the old grant
   (`tappingAnotherNodeEndsRequestsStartedUnderTheOldOne`).
6. A Tor node can't be connected without the proxy (`torNodeWithoutProxyIsRefused`), and with a proxy every node
   uses it (`proxyCarriesEveryNode`).

A request that has already sent its bytes when the kill switch fires can't be recalled. Its connection is closed and
its reply is discarded.

## Certificates

Node certificates are neither checked nor stored (`NodeTls`), as in wallet2 and Monero GUI with the default
`--daemon-ssl autodetect`. Most nodes use a self-signed certificate, and monerod makes a new one at every start unless
given one (`contrib/epee/src/net_ssl.cpp`).

HTTPS protects against someone who only listens, not against someone who can intercept the connection. Such an
attacker sees what a node sees (the IP address and the wallet's sync requests) and can send false chain data. `.onion`
nodes are authenticated by their address.

## Trusted node

A node is untrusted unless the user marks it "Trusted node". The flag is passed to wallet2 before every sync step
(`set_trusted_daemon`); changing it doesn't disconnect. In wallet2 v0.18.5.5 it allows rescanning past transactions
(`wallet2.cpp` ~1941), sends unspent pre-RingCT amounts in output-histogram requests (~12539), shows the daemon's own
error strings (~13863, ~16331) and uses a finer chain history on the first sync (~4147).

## Network log

Every `ConsentRecord` becomes a log row: timestamp, destination, Tor or clearnet, request path, bytes sent and
received, and result. The last 1000 stay in memory and are shown in Settings › Log. The user can export or clear them.
