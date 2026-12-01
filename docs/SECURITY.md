# Security model

## Scope and goals

Veil protects an account-free, online-only messenger against:

- Network surveillance and traffic correlation by intermediaries.
- Contact impersonation and unverified key substitution.
- Message replay, reordering, and cross-conversation counter interference.
- Provider compromise, because Veil has no central application provider.
- Plaintext media exposure at rest and media chunk tampering.
- Accidental disclosure through cloud backup, device transfer, screenshots, or lock-screen previews.

Veil does not claim to protect against a fully compromised operating system, device seizure with an unlocked device, malicious group owners, or global network adversaries capable of robust traffic correlation.

## Security layers

### Network privacy

- In-process Tor v3 onion service on every device.
- Per-contact X25519 Tor client-authorization keys on the dialing side. The onion service does not yet enforce them (see residual risks).
- Loopback-only SOCKS5 transport.
- Fixed public onion port `37107` shared by all peers.
- No cleartext fallback, public-IP connection path, DNS lookup, or central relay server.
- Tor `SafeSocks`, internal-address rejection, safe logging, and restricted hidden-service ports.

Tor protects routing; it does not replace application-layer encryption.

### Identity and pairing

- Stable user IDs are derived from Signal identity public keys.
- Contact cards are signed by the Signal identity private key, binding the independent Ed25519 signing key, onion address, and prekey bundle to that identity.
- Invites and protocol envelopes use domain-separated Ed25519 signatures over canonical JSON.
- Safety numbers use both Signal identity keys and stable user IDs.
- Invites expire, are single-use, and contain random pairing secrets stored as hashes.
- Invites travel as `veil://invite` links or raw text. The link is a bearer secret: whoever holds it can attempt pairing until it is consumed or expires. Its payload is signed, so alteration is detected at import.
- Incoming links and shared text are never auto-imported: the app shows the sender's name, onion address, and expiry and requires an explicit confirmation tap. Link parsing is total (malformed input yields rejection, not an exception), size-capped, and full cryptographic validation still runs at import.
- A successful pairing migrates to stable contact Tor authorization, revokes the invite-only credential, and deletes completed invite state.
- Existing contacts cannot silently change Signal identity or signing key.

### Message confidentiality and integrity

- Signal Protocol double ratchet for every peer connection.
- Mandatory Kyber prekeys in addition to EC prekeys.
- Persistent Signal identity, session, prekey, Kyber, and sender-key stores.
- Unknown prekey attempts are rate-limited, and state created by a rejected frame is cleaned up. A rejected frame never discards a session that already existed.
- A sender id must hash from the identity key of the session that decrypted the frame, so a first-use session cannot be filed under someone else's id.
- An incoming connection carries no outbound traffic, and replaces no other connection, until one of its frames has fully authenticated. A rejected frame closes only the socket that carried it.
- Every signed envelope is verified before feature dispatch.
- Timestamp skew, UUIDs, sender IDs, payload types, and payload-bound scopes are validated.

### Replay protection

Counters are monotonic per sender and protocol scope. Direct conversations, group setup, group relays, media chunks, pairing, and connection maintenance use separate scopes where required.

The database updates replay counters and message state transactionally. Outgoing counter allocation and socket writes are serialized so a message cannot be persisted with a counter that is later reused.

### Group security

- Group membership is bound to Signal identity keys and stable user IDs.
- Known contacts must match their previously verified identity and signing key.
- Sender-key distribution messages are signed by the member's identity key and sealed with HPKE and group/epoch/sender/recipient associated data, so the relaying owner cannot substitute another member's key without that member's identity key.
- Group messages carry an inner Ed25519 signature and sender-key signature.
- Membership changes create a new epoch and fresh sender keys.
- Leaving immediately removes local group state and purges sender keys.
- Two-person groups are disbanded rather than retained as invalid singleton groups.

### Media security

- Random per-attachment XChaCha20-Poly1305-IETF keys.
- Chunk associated data binds attachment UUID, index, format version, and full-file digest.
- Incoming chunks are authenticated before disk commit.
- Full plaintext SHA-256 verification is required before an attachment is marked ready.
- MIME sniffing, size limits, image pixel limits, and video duration limits are enforced.
- Pending and total encrypted-media quotas bound metadata-only and partial-transfer abuse.
- Video decrypts on demand without a plaintext cache file.
- Photos the recipient would refuse (too large, or HEIC/AVIF) are re-encoded in memory; no plaintext
  copy is written.

### Self-update

This adds a trust boundary: whoever holds the app signing key and can publish releases decides what
code runs on the device.

- Release checks and downloads travel only through Tor, over HTTPS with host-name verification, with
  a generic user agent and no identifiers. GitHub sees a Tor exit fetching this repository's release.
- The manifest is not trusted for authenticity. An APK is installed only if its package name matches,
  its version code is higher, and its signing certificates equal the running app's; Android enforces
  the signature again at install time.
- A hostile or compromised repository can withhold updates, but cannot install unsigned code or
  downgrade. A stolen signing key together with release access can ship malicious code, which
  installs without a prompt once the user has allowed Veil to install apps.
- Users can turn automatic updates off in Settings → About.

### At-rest protection

- SQLCipher database with a random 32-byte passphrase.
- Android Keystore AES-256-GCM wrapping of the database passphrase.
- Foreign keys and `secure_delete` enabled.
- Removing a contact or leaving a group also deletes that conversation's encrypted media files.
- Cloud backup and device transfer excluded for all app domains.
- Screenshots blocked with `FLAG_SECURE`.
- No analytics or advertising SDKs.

Identity, chats, reactions, and history persist until explicit deletion, Android storage clear, or uninstall.

### Notification privacy

- High-importance notification channel for received messages.
- Notification posted immediately after authenticated persistence.
- Lock-screen visibility is private.
- A generic public version hides sender and content on locked devices.
- Message previews are disabled by default.
- No message content is sent to FCM or another push provider.

## Residual risks and accepted limitations

0. **Onion service access is open.** No `authorized_clients` entries are written, so anyone who learns an onion address can connect to it. Application-layer authentication still applies, but connection slots and the unknown-prekey budget can be exhausted by such a peer.
1. **Group owner visibility.** The owner relays and participates in group traffic, so it can read or censor content. Veil is not a blind group relay.
2. **Local Tor credential removal.** Deleting this device's authorization file blocks this device but does not invalidate a copied credential on another device. Strong network revocation requires rotating the onion service.
3. **Android background policy.** Doze, OEM battery management, restricted networks, and force-stop can delay or prevent delivery. The foreground service and wake lock reduce but cannot eliminate this.
4. **Online-only behavior.** Messages are not queued while a peer is offline. Tor bootstrap and peer availability affect delivery latency.
5. **Traffic analysis.** Tor reduces routing visibility but does not guarantee anonymity against a global observer or application-level timing analysis.
6. **Compromised endpoint.** Malware, root, a malicious keyboard, screen capture outside Android's screenshot controls, or an unlocked seized device are outside the first-version threat model.
7. **Keystore availability.** The database key is not user-authentication-bound so background messaging can continue while locked. This favors availability over unlocked-device seizure resistance.
8. **Media metadata.** Photos and videos that need no conversion are sent byte for byte, including
   embedded EXIF data such as capture location. File names are not preserved as plaintext, but MIME type, dimensions, duration, size, and timing remain visible to participants and may be visible to network observers as traffic characteristics.
9. **Invite link exposure.** The share link contains everything needed to pair. Any app that reads the clipboard, and any channel used to deliver it, can capture it before the intended recipient. Single-use consumption and 24-hour expiry bound but do not eliminate this; screenshots are blocked inside Veil but not in the receiving app.
10. **No security guarantee.** Independent review and device testing reduce risk but cannot prove the absence of defects.

## Operational guidance

- Verify every contact's safety number through a second channel before sending.
- Share invites only with the intended person; the link is a bearer secret, and clipboard and the delivery channel can expose it. Prefer a channel both parties already trust, and share it one-to-one.
- Disable Android battery optimization for Veil if reliable background delivery is required.
- Keep the device updated and avoid rooted or modified systems for sensitive use.
- Remove a contact when trust is lost. Understand that a previously copied Tor credential is not strongly revoked until onion rotation.
- Do not enable message previews on a shared or locked device unless the privacy tradeoff is acceptable.
- Use small private groups when owner visibility is unacceptable.

## Release checklist

Before treating a build as production-ready:

- [ ] All JVM unit tests pass.
- [ ] Android lint reports zero errors.
- [ ] Debug and R8 release builds complete.
- [ ] Required native libraries are present for every shipped ABI.
- [ ] Cryptography, SQLCipher, Signal handshake, and contact-proof tests pass on physical devices.
- [ ] Tor bootstrap and onion-service publication are verified on Android 12 and Android 13.
- [ ] Two isolated devices complete invite, safety-number, 1:1 chat, acknowledgment, and reaction flows.
- [ ] Images, animated GIFs, and videos transfer, authenticate, persist, and render correctly.
- [ ] Group creation, bidirectional relay, leave, removal, and two-person disbanding are verified.
- [ ] Notifications arrive while the app is backgrounded and the screen is locked.
- [ ] Boot restart and battery-optimization behavior are verified on target OEMs.
- [ ] Offline sends fail without queueing or false delivery state.
- [ ] Contact removal revokes local access and deletes direct history/session state.
- [ ] Backup, device transfer, cleartext traffic, and screenshot protections are verified.
- [ ] Release signing, versioning, dependency licenses, and distribution controls are reviewed.
- [ ] A fresh independent security review is completed against the release commit.

## Reporting a vulnerability

Do not include live invites, pairing secrets, private keys, onion credentials, message content, or exploitable details in a public issue. Coordinate privately with the project maintainer, identify the affected version and component, and provide a minimal reproduction using test data.
