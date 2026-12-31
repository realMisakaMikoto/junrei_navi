# Runtime egress policy input

[`egress-hosts.json`](./egress-hosts.json) is the complete application-layer HTTPS host inventory for the backend (v2 and v3 APIs). Region-data source and license URLs are metadata only and are never fetched at runtime. The Firebase issuer URL is used only as a JWT claim value.

The API container resolves both retired map and bus origins to its own loopback address, with no listener on port 443. Keep those overrides when rolling back. Test them from inside the candidate and the live container. They cover the old clients' hostname lookups only.

This inventory is **not enforcement**. Docker Compose does not provide a portable FQDN egress allowlist, and these providers may rotate addresses. Do not translate the file into permanent static-IP firewall rules. Production release remains blocked until the actual host/container network topology is inventoried and a DNS-aware host, proxy, or network policy enforces:

- TCP 443 only to the exact hostnames in the inventory (`api.transitous.org` is reached only when `ANITABI_TRANSITOUS_ENABLED=1`, `www.google.com` only when `ANITABI_WEB_GOOGLE_ENABLED=1`; leave optional hosts out where their switch is off);
- DNS only to the operator-approved resolver required by that enforcement mechanism;
- default-deny application-container egress to every other destination;
- no transparent HTTP proxy that records URLs, query strings, credentials, or coordinates;
- AMap console restriction to the verified production egress IP.

Before release, prove allowed connections succeed and a connection to a non-inventory hostname fails from the same container network namespace. Also prove that blocking AMap returns a safe unavailable response without falling back to Google, blocking Google does not redirect traffic to AMap, and blocking Transitous makes v3 Japanese transit fail closed without falling back to Google Routes. With `ANITABI_WEB_GOOGLE_ENABLED=1`, prove that blocking `www.google.com` leaves roads on Google Routes and Japanese transit on Transitous. Baidu and 车来了 are phone-only sources. Remove both hosts from runtime policy, including during rollback. Check the deny policy independently of upstream call counters. Neither service should be contacted by the API. Record only hostnames, status/error codes, and timestamps; never record full upstream URLs or request/response bodies.

## Separate anonymous session service

[compose.auth.yaml](compose.auth.yaml) isolates login and renewal from the route API, its provider keys and its database. The session container has only an internal network. Its [TCP proxy](session-proxy.cfg) permits TLS to three exact names: `identitytoolkit.googleapis.com` for anonymous signup, `securetoken.googleapis.com` for renewal and `www.googleapis.com` for the existing Firebase signing key verifier. No other SNI has an upstream. The proxy cannot inspect the HTTP contents. Keep the route API inventory unchanged.

Verify the loopback ingress, the three allowed TLS names, a denied hostname and the absence of direct external access from the session container. Publish only the exact HTTPS resource via [nginx-session.conf](nginx-session.conf), with proxy headers overwritten and request logging disabled.
