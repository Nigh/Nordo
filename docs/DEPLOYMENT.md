# Single-container deployment

From the repository root run:

```sh
export NORDO_IMAGE=nordo:local
export NORDO_BIND=127.0.0.1:8080
make docker-build
docker compose up -d
docker compose exec nordo /nordo setup-token
curl -f http://127.0.0.1:8080/readyz
```

Use localhost to complete first setup within 30 minutes. Keep the token private. After expiry the local token command generates a fresh code. A completed instance rejects setup. Compose builds the image locally if missing. Use docker compose up -d --build after source changes. For a published image, set NORDO_IMAGE to the desired GHCR tag and NORDO_PULL_POLICY to always. Pin a version for predictable upgrades.

The scratch container runs as 10001:10001. Its named volume stores the database, WAL files and backups. For a bind mount prepare a **new empty** directory writable by that user and replace the volume with `./data:/data`. Never use `down -v` on an instance containing real data. Use local storage with SQLite locking semantics.

| Variable | Flag | Default |
|---|---|---|
| NORDO_HOST | --host | 0.0.0.0 |
| NORDO_PORT | --port | 8080 |
| NORDO_DATA_DIR | --data-dir | /data |
| NORDO_BASE_URL | --base-url | inferred origin |
| NORDO_ALLOW_REGISTRATION | --allow-registration | false on first boot |
| NORDO_LOG_LEVEL | --log-level | info |
| NORDO_TRUSTED_PROXIES | --trusted-proxies | empty |
| NORDO_CHANGE_RETENTION_DAYS | --change-retention-days | 90 |

Pass additional variables through the service environment section. Flags override environment variables. Explicit registration configuration takes precedence over the admin endpoint. Changing the internal port requires matching the Compose mapping. Health endpoints are /healthz and /readyz.

## HTTPS

Serve from the root of a dedicated hostname. Set NORDO_BASE_URL to the public origin, for example https://tasks.example.org. Production PWA installation and service workers require HTTPS. Plain HTTP on localhost is useful for development. Restrict forwarded headers to your actual proxy IP or CIDR in NORDO_TRUSTED_PROXIES.

Caddy on the host:

```caddy
tasks.example.org {
    reverse_proxy 127.0.0.1:8080
}
```

Nginx inside a TLS server block:

```nginx
location / {
    proxy_pass http://127.0.0.1:8080;
    proxy_set_header Host $host;
    proxy_set_header X-Forwarded-Proto $scheme;
    proxy_set_header X-Forwarded-For $remote_addr;
    proxy_buffering off;
    proxy_read_timeout 120s;
    client_max_body_size 64m;
}
```

For Traefik attach the service to the proxy network, target container port 8080 and enable TLS on the hostname router. For Cloudflare Tunnel map the hostname to the private service URL. Disable edge caching for /api/* and preserve event-stream responses. A tunnel provider may see data in transit. No proxy or tunnel is required locally.

Before upgrading, make and copy a verified backup. Recreate the service with the same volume. Schema migration runs at startup. Verify /readyz, login and a test sync before retiring the previous image.
