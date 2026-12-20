# Private journey planner

Cloudflare Worker exposing authenticated `POST /plan`. It keeps the Google Routes API key on the server. The Android app stores only the private service URL and access token in its app sandbox; backup/transfer of preferences is disabled.

## Connect

1. Obtain a Google Maps server key with Routes API access. A Maps Demo Key can be used for prototyping subject to Google's eligibility, terms and daily limits. Production use needs an appropriate Google Cloud project and billing configuration.
2. Use a separate server key. Do not reuse the website-restricted Maps JavaScript key from FW Dispatch.
3. Restrict the Google key to Routes API. Configure Google request quotas and cost alerts before production. Traffic-aware requests may use a different billing tier from basic routing.
4. In this directory, run `npm install`, then authenticate Wrangler to the account that will host the Worker.
5. Choose a unique `namespace_id` for `PLAN_LIMITER` in `wrangler.toml`.
6. Set `GOOGLE_MAPS_API_KEY` and a strong random `APP_TOKEN` using `npx wrangler secret put NAME`. Never commit these values or print them into build logs.
7. Run `npm test`, then `npx wrangler deploy`.
8. Enter the returned HTTPS service URL and the matching access token in FW Route's online planning connection settings.
9. Validate a short known route, then a route requiring a break, before relying on estimates. Compare the expected truck journey and access points with the actual route.

No secrets, account IDs or deployment URL are included in this repository. The Worker refuses planning if its key, token or rate limiter is missing. Requests are limited locally by Cloudflare to three plans per minute and at most forty road requests per plan. These limits reduce accidental demand but are not a strict billing cap; Google project quotas should enforce the owner's chosen budget.

## Inputs

The payload supplies a start coordinate, ordered job stops with stable IDs, pickup/drop-off/break types, dwell minutes, a departure epoch timestamp, actual work already completed, rest duration, a vehicle speed cap, an optional extra travel margin and saved approved truck-stop coordinates. A timed plan currently supports up to twenty jobs. Manual Google Maps routing supports longer lists by sectioning them.

The service does not change job order. The app offers a separately labelled approximate order suggestion. Addresses, coordinates and route metadata are not logged or persisted by the Worker. Google receives coordinates for road-time queries. Overpass receives a corridor of coordinates when parking suggestions are needed. Provider infrastructure may process request metadata according to its own policies.

## Break candidates

Approved places are evaluated first using actual road travel times to the candidate and the next job. A candidate must fit before the work deadline and must not require an excessive detour. Only after approved locations fail does the service look up explicitly tagged HGV parking, when allowed.

Mapped private/no-access parking, underground/multistorey parking, prohibited HGV access and zero HGV capacity are excluded. Available height/length restrictions are shown, but not automatically matched to a vehicle profile. HGV tags are evidence of mapped access, not proof that a particular transporter fits or that a space will be available. The driver must inspect and confirm new suggestions. Sparse or outdated data can mean no suggestion is available.

OpenStreetMap source attribution: https://www.openstreetmap.org/copyright

Parking queries use the Dresel Oceania endpoint for New Zealand/Australia-area routes, with the global Private.coffee endpoint as a fallback. Other areas use Private.coffee. Both publish policies permitting this kind of application. Public instance availability and data coverage can vary. The Oceania endpoint returned valid JSON in the initial smoke test; the global endpoint was temporarily unavailable. No application traffic is sent to the OSM community-maintenance instance at overpass-api.de. Plan for a dedicated or commercial data provider if usage grows.

## Testing

`npm test` uses injected road/parking fixtures. It makes no paid Google request. Live Google response compatibility, route snapping, parking access and actual on-device behaviour require integration testing with the connected account.
