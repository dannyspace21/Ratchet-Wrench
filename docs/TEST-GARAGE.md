# Automated Vehicle Test Garage

The test garage is a **development-only fixture**. It does not create vehicles in a real account, does not run during normal app startup, and does not change the existing \`RW_SEED_SAMPLE_DATA\` behavior.

## What's included

- 120 deterministic vehicle scenarios covering 120 distinct make/model combinations across 20+ manufacturers, cars, trucks/SUVs, motorcycles, gasoline, hybrid, diesel and electric profiles.
- Synthetic VINs, synthetic detailed specification profiles, synthetic maintenance/repair histories, synthetic part numbers, illustrative parts/labor/other costs, reminders and odometer readings.
- Deliberate edge cases: missing VIN, no history, high mileage, zero-cost service, unitemized/unknown cost, same-day records and optional missing specs.
- Independent expected vehicle totals and checks for itemized-cost consistency.
- An API round-trip test that creates all 120 vehicles and persists entries, parts and reminders in pytest's isolated temporary database.
- An optional NHTSA vPIC refresher that retrieves real make/model names and records whether a curated model name matches. It does not claim that a model-name match verifies year, trim, engine, transmission or other detailed specifications.

**Important provenance rule:** the detailed specifications, VINs, histories, part numbers and prices in the fixture are synthetic. The prices are not repair quotes. NHTSA results only validate model-name presence; they are not used to fabricate missing technical specifications.

## Run locally

From the repository root:

\`\`\`bash
cd server
python -m pip install --require-hashes --only-binary=:all: -r requirements.txt
python -m pip install --require-hashes -r requirements-dev.txt

# Run all server tests, including the 120-vehicle API round-trip.
python -m pytest -q -p no:cacheprovider

# Optional: refresh the public NHTSA make/model catalog.
python tests/vehicle_garage.py refresh-nhtsa --output /tmp/nhtsa-model-catalog.json

# Generate and validate the dataset.
python tests/vehicle_garage.py generate --count 120 --seed 20261129 \
  --nhtsa-catalog /tmp/nhtsa-model-catalog.json \
  --output /tmp/ratchet-wrench-test-garage.json
python tests/vehicle_garage.py validate \
  --input /tmp/ratchet-wrench-test-garage.json --minimum 100
\`\`\`

If the NHTSA refresh is unavailable, omit \`--nhtsa-catalog\`. Dataset generation and regression tests do not depend on network access.

## GitHub automation

The \`Vehicle test garage\` workflow runs on pull requests, pushes to main and development branches, manual dispatch, and a weekly schedule. It runs the full server pytest suite (including the 120-vehicle API round-trip), web unit tests, Android unit tests and lint, optionally refreshes NHTSA's public model catalog, generates the dataset, validates expected totals, and uploads the generated dataset/report as a downloadable workflow artifact.

A failed regression test fails the workflow. An unavailable NHTSA endpoint is informational and does not make ordinary regression tests flaky.

## Ask Claude to run it

> Run the complete Ratchet Wrench server regression suite, including the 120-vehicle test-garage API round-trip. Generate and validate the test-garage dataset, reconcile all expected cost totals, inspect every failure, and report the exact test results. Do not use production data, merge the branch, or deploy the application.

## Extending coverage

Add new curated model scenarios to \`server/tests/vehicle_garage.py\`'s \`MODELS\` list. Keep technical profile values clearly marked synthetic unless a primary source verifies them. Add application behavior tests to \`server/tests/test_vehicle_garage.py\` and preserve fixed seeds so failures can be reproduced.
