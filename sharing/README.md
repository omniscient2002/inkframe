# Private sharing pilot

This loopback Python and SQLite prototype demonstrates private hosting before cloud provision and account integration.

    python3 sharing/server.py --data /tmp/inkframe-private-demo create "Family Library"
    python3 sharing/server.py --data /tmp/inkframe-private-demo serve
    PYTHONDONTWRITEBYTECODE=1 python3 -m unittest -v sharing.test_server

The create command prints the owner credential. Send it in the Authorization bearer header. An owner can create an invitation with POST /v1/invitations, providing alias and role in JSON. Roles are viewer and contributor. Redeem the invitation once through POST /v1/redeem with the invite field to obtain a member credential. Invitations are one-hour bearer secrets in this pilot.

A member browses GET /v1/library and GET /v1/files. Supply the returned cursor as after for the next page. An owner or contributor can POST file bytes to /v1/files?name=encoded-name with Content-Length. Download from GET /v1/files/<id> and verify the SHA-256 from the listing. An owner lists redeemed memberships at GET /v1/members and revokes a member or invitation through POST /v1/revoke with its id.

The development server listens on localhost and implements complete transfers. The production design adds account-bound invitations, authenticated HTTPS, managed storage, quotas, scanning, resumable transfers, and an Android client. Use synthetic files for the pilot.

## Android pilot

Open **Shared** in Inkframe’s library header. Owners can **Connect existing library** with an owner credential. A member chooses **Join with invite** and enters the same server origin and their single-use code. The Android pilot requires an HTTPS reverse proxy with a certificate trusted by the phone in front of the loopback service. Configure the proxy to stream uploads up to the pilot’s 512 MiB limit. The Python development server stays on localhost.

The client supports browsing one connected library at a time, owner invitations and member revocation, contributor uploads, and verified downloads in the app’s Downloads screen. Readable files can be copied into the reading library, opened with the Android file handler, or exported through Android’s save dialog. Transfers run in the foreground. Downloads can pause and resume the same file version using HTTP byte ranges. A server that returns a full response starts the transfer again, and the client verifies the final SHA-256 before publishing an offline copy.

## Moderated public catalog pilot

The public routes are disabled unless the operator starts the loopback service with the catalog flag.

    python3 sharing/server.py --data /tmp/inkframe-private-demo serve --enable-public-catalog

An owner can upload an explicit review candidate to POST /v1/files?name=sample.epub&public_candidate=1 and submit it to POST /v1/publications. The submission includes file_id, title, creator, description, license, and private evidence for the review. Existing private uploads stay ineligible. The operator can list pending or reported titles with review-queue and record an explicit decision with the moderate command.

    python3 sharing/server.py --data /tmp/inkframe-private-demo review-queue
    python3 sharing/server.py --data /tmp/inkframe-private-demo moderate PUBLIC_ID approve "Fixture reviewed"

Inkframe’s Community → Discover public files screen connects to a configured HTTPS catalog. It displays approved metadata and opens the file download in a browser. The server checks current publication state on every request. An owner can withdraw a listing through POST /v1/public/files/PUBLIC_ID/withdraw. An authenticated sharing member can flag approved content through POST /v1/public/files/PUBLIC_ID/report with a reason.

The pilot still needs production hosting, account integration, abuse controls, file scanning, a staffed moderation workflow, and public publishing and reporting interfaces before public rollout. Use synthetic files when validating locally.
