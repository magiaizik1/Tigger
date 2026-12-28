# TIGGER shared online server — deployment and acceptance

The code is ready to configure; this repository does not provision a hosting account, domain or live HTTPS endpoint. No real server URL is bundled until the team has deployed it.

## Deploy one shared server

1. Provision a Linux host with Docker Engine and Docker Compose, sufficient persistent disk and public inbound TCP ports 80 and 443. Point the DNS A/AAAA record for your domain (or subdomain) to the host. Do not publish port 8080.
2. Copy the repository to the host (the Docker image needs the existing src/ and lib/ directories). Set the actual hostname, without a scheme, and build:

   ```sh
   export TIGGER_DOMAIN=play.your-domain.example
   docker compose config
   docker compose up -d --build
   docker compose logs -f tigger proxy
   ```

   Replace the example hostname. Caddy obtains and renews a TLS certificate when DNS and HTTP/HTTPS firewall configuration are correct. Java listens privately at loopback port 8080 in the proxy network namespace. No bearer tokens belong in URLs, logs or source control.
3. Open https://YOUR-ACTUAL-DOMAIN/ in a browser and confirm the certificate is valid. Set `online.url=https://YOUR-ACTUAL-DOMAIN/` in `src/Web/online.properties` before building the release JAR. Alternatively set `TIGGER_ONLINE_URL` on each desktop, or pass `-Dtigger.online.url=https://YOUR-ACTUAL-DOMAIN/` before `-jar`.
4. While testing the deployment, the original development CLI remains available on private LAN/localhost. Do not expose its plain HTTP listener on the public internet.

## Persistence and backups

Run exactly one Java instance for each volume (the launcher also locks the data directory). `tigger_data` contains waiting-room manifests, started room manifests, versioned journals, checkpoints, profile sessions/profiles, question database, learning/tournament databases and Game.csv. Caddy volumes hold TLS state. Do not run `docker compose down -v` unless you intend to delete all server data. Back up the volumes while the server is stopped and protect the backups as private data. Restore to an isolated test instance before relying on a backup.

Waiting rooms persist until their existing idle-timeout policy removes them; after restart, human seats reconnect with their original credentials and acknowledge readiness again. Started rooms establish an initial save, checkpoint accepted history and flush on orderly shutdown. A hard crash can still lose the latest unconfirmed checkpoint; the existing save indicator is authoritative. Active archived games and completed games can reconnect with original seat credentials; abandoned games are not restored as active games. Profile sessions and seat tokens are browser-session-specific: use the original browser tab/session and do not clear its storage. Desktop profiles are intentionally distinct from online profiles.

## Required end-to-end acceptance (not yet performed on the internet)

- Desktop Play Online opens the actual HTTPS address; two independent browsers on different networks (e.g. Wi-Fi and cellular hotspot) open the same server.
- Register separate online profiles, create a room and send the invite link; join with a different color, ready both players and start. Compare the board, dice, turns, questions and events on both clients. Confirm illegal/out-of-turn actions remain rejected.
- Disconnect a browser from its network and reconnect using its original seat. Repeat in the waiting room and after starting a game; ensure the connection status and permitted actions agree with the authoritative state.
- Stop and start only the Java container (`docker compose restart tigger`) while a waiting room and a saved active game exist, then reconnect both players using their original tabs. Verify profiles, room codes, saved game version, turns, and completed history; do not recreate profiles or seats.
- Complete a full game and test reconnect after idle archival. Verify a different room/code does not see another room's private information.
- Verify the Java listener is not reachable directly from the public internet, TLS certificate/redirect work, and no credentials are logged. Record the test date, endpoint (no tokens), participants, screenshots, and results in the release checklist.
- If using managed hosting instead of the Compose VPS deployment, configure a single replica, a persistent mounted data directory (TIGGER_DATA_DIR), and an HTTPS reverse proxy. Do not enable loopback forwarded-IP trust unless the proxy is the sole direct caller and overwrites the header. If the hosting provider requires a container-wide listener, pass --host 0.0.0.0 explicitly and restrict it to the provider's private proxy network. The launcher defaults to loopback. Some services' timeouts may need adjustment for long polling.
