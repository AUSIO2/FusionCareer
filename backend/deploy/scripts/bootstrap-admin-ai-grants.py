#!/usr/bin/env python3
"""Insert missing phase-one admin grants through the audited SUPERADMIN API.

Default: read-only plan. --apply inserts only missing grants. Existing grants,
including disabled, expired or restricted grants, are retained for human review.
Credentials are read from a private file or ADMIN_AI_SUPERADMIN_TOKEN, never argv.
Only HTTPS or an HTTP loopback SSH-forwarded endpoint is accepted.
"""

import argparse
import datetime as dt
import hashlib
import json
import os
from pathlib import Path
import stat
import sys
import urllib.error
import urllib.parse
import urllib.request

PERMISSIONS = [
    "admin.ai.use", "admin.job.content.write", "admin.job.read",
    "admin.analysis.job.read", "admin.analysis.application.read",
    "admin.analysis.favorite.read", "admin.job.publish.propose",
    "admin.job.unpublish.propose", "admin.job.publish.approve",
    "admin.job.unpublish.approve", "admin.change.read", "admin.job.import.publish",
]
SCOPE = {"type": "GLOBAL"}


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


class Api:
    def __init__(self, base_url, token):
        parsed = urllib.parse.urlsplit(base_url)
        if (parsed.username or parsed.password or parsed.query or parsed.fragment
                or parsed.scheme not in {"http", "https"} or not parsed.hostname):
            raise ValueError("invalid base URL")
        if parsed.scheme == "http" and parsed.hostname not in {"127.0.0.1", "localhost", "::1"}:
            raise ValueError("HTTP requires a loopback SSH-forwarded endpoint")
        self.base_url = base_url.rstrip("/")
        self.token = token
        # Do not allow environment HTTP proxies to receive a loopback credential.
        self.opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())

    def call(self, method, path, body=None):
        data = None if body is None else json.dumps(body).encode("utf-8")
        request = urllib.request.Request(self.base_url + path, data=data, method=method,
                                        headers={"Fusion-Token": self.token,
                                                 "Content-Type": "application/json"})
        try:
            with self.opener.open(request, timeout=30) as response:
                payload = json.load(response)
        except urllib.error.HTTPError as error:
            # Do not print response bodies, request headers or token-bearing URLs.
            raise RuntimeError(f"{method} {path}: HTTP {error.code}") from None
        if payload.get("code") not in (0, 200):
            raise RuntimeError(f"{method} {path}: application code {payload.get('code')}")
        return payload.get("data")


def private_write(path, value):
    descriptor = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(descriptor, "w", encoding="utf-8") as output:
        json.dump(value, output, ensure_ascii=False, indent=2)
        output.write("\n")


def bootstrap(api, candidates, actor_id, reason, apply, receipt):
    actor = api.call("GET", "/user/me")
    if (str(actor.get("id")) != actor_id or actor.get("role") != "SUPERADMIN"
            or actor.get("status") != "NORMAL"):
        raise ValueError("authenticated authorizer is not the declared active SUPERADMIN")
    receipt.update({"authorizerId": actor_id, "reason": reason,
                    "scope": SCOPE, "permissions": PERMISSIONS,
                    "mode": "APPLY" if apply else "PLAN", "results": []})
    for candidate in candidates:
        target = str(candidate["userId"])
        user = api.call("GET", "/admin/user/" + target)
        if (str(user.get("id")) != target or user.get("role") not in {"ADMIN", "SUPERADMIN"}
                or user.get("status") != "NORMAL"):
            raise ValueError(f"target {target} is no longer an active administrator")
        existing = api.call("GET", f"/admin/access/users/{target}/grant")
        if str(existing.get("version")) != str(candidate["existingGrantVersion"]):
            raise ValueError(f"target {target} grant changed since candidate export; re-export")
        entry = {"userId": target, "role": user["role"], "before": existing}
        receipt["results"].append(entry)
        if str(existing.get("version")) != "0":
            entry["action"] = "PRESERVE_EXISTING_REVIEW_SEPARATELY"
            continue
        body = {"expectedGrantVersion": "0", "permissions": PERMISSIONS,
                "scope": SCOPE, "enabled": True, "validUntil": None,
                "reason": reason}
        entry["request"] = body
        if not apply:
            entry["action"] = "WOULD_CREATE_MISSING_GRANT"
            continue
        # Service CAS protects concurrent authorization; a 409 aborts this run.
        after = api.call("PUT", f"/admin/access/users/{target}/grant", body)
        if (str(after.get("version")) != "1" or after.get("enabled") is not True
                or after.get("scope") != SCOPE or set(after.get("permissions", [])) != set(PERMISSIONS)):
            raise RuntimeError(f"target {target} returned an unexpected created grant")
        entry.update({"action": "CREATED", "after": after,
                      "auditResourceType": "ADMIN_GRANT", "auditToVersion": "1"})


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", required=True)
    parser.add_argument("--candidates", required=True, type=Path)
    parser.add_argument("--authorizer-id", required=True)
    parser.add_argument("--reason", required=True)
    parser.add_argument("--token-file", type=Path)
    parser.add_argument("--receipt", required=True, type=Path)
    parser.add_argument("--apply", action="store_true")
    args = parser.parse_args()
    if not args.authorizer_id.isdigit() or not 1 <= len(args.reason.strip()) <= 1000:
        raise ValueError("positive authorizer ID and 1..1000-character reason required")
    if args.receipt.exists():
        raise ValueError("receipt already exists; choose a new receipt path")
    if args.token_file:
        if args.token_file.is_symlink() or not stat.S_ISREG(args.token_file.stat().st_mode):
            raise ValueError("token file must be a regular non-symlink file")
        if args.token_file.stat().st_mode & 0o077:
            raise ValueError("token file must have private mode 0600 or 0400")
        token = args.token_file.read_text().strip()
    else:
        token = os.environ.get("ADMIN_AI_SUPERADMIN_TOKEN", "").strip()
    if not token or "\n" in token or "\r" in token:
        raise ValueError("missing or malformed SUPERADMIN session token")
    candidate_bytes = args.candidates.read_bytes()
    candidates = [json.loads(line) for line in candidate_bytes.decode().splitlines() if line.strip()]
    ids = [str(item["userId"]) for item in candidates]
    if not candidates or any(not value.isdigit() for value in ids) or len(set(ids)) != len(ids):
        raise ValueError("candidate manifest must contain unique numeric user IDs")
    if any(item.get("role") not in {"ADMIN", "SUPERADMIN"} or item.get("status") != "NORMAL"
           or not str(item.get("existingGrantVersion", "")).isdigit() for item in candidates):
        raise ValueError("candidate manifest includes invalid role, status or grant version")
    receipt = {"startedAt": dt.datetime.now(dt.timezone.utc).isoformat(),
               "candidateManifestSha256": hashlib.sha256(candidate_bytes).hexdigest()}
    try:
        bootstrap(Api(args.base_url, token), candidates, args.authorizer_id,
                  args.reason.strip(), args.apply, receipt)
        receipt["status"] = "COMPLETE"
    except Exception:
        receipt["status"] = "FAILED_CHECK_PARTIAL_RESULTS"
        raise
    finally:
        receipt["finishedAt"] = dt.datetime.now(dt.timezone.utc).isoformat()
        private_write(args.receipt, receipt)
    print(json.dumps({"status": receipt["status"], "mode": receipt["mode"],
                      "targets": len(candidates), "receipt": str(args.receipt)}))


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        print(f"grant bootstrap stopped: {type(error).__name__}: {error}", file=sys.stderr)
        raise SystemExit(1)
