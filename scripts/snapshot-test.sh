#!/bin/bash
# Comprehensive Snapshot and Concurrency Test Script
# Tests: Multiple releases of same version, sync accuracy, concurrency

set -e

# Required env: NEXUS2_USER, NEXUS2_PASSWORD, NEXUS3_USER, NEXUS3_PASSWORD. Optional: NEXUS2_URL, NEXUS3_URL.
NEXUS2_URL="${NEXUS2_URL:-http://localhost:8181/nexus}"
NEXUS3_URL="${NEXUS3_URL:-http://localhost:8082}"
: "${NEXUS2_USER:?Set NEXUS2_USER}"
: "${NEXUS2_PASSWORD:?Set NEXUS2_PASSWORD}"
: "${NEXUS3_USER:?Set NEXUS3_USER}"
: "${NEXUS3_PASSWORD:?Set NEXUS3_PASSWORD}"

TIMESTAMP=$(date +%s)
PASSED=0
FAILED=0

# Color codes
GREEN='\033[0;32m'
RED='\033[0;31m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m'

log_pass() {
    echo -e "   ${GREEN}✓ $1${NC}"
    PASSED=$((PASSED+1))
}

log_fail() {
    echo -e "   ${RED}✗ $1${NC}"
    FAILED=$((FAILED+1))
}

log_info() {
    echo -e "   ${YELLOW}ℹ $1${NC}"
}

log_section() {
    echo -e "\n${BLUE}━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━${NC}"
    echo -e "${BLUE}   $1${NC}"
    echo -e "${BLUE}━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━${NC}"
}

# Convert groupId to path without introducing backslashes
group_to_path() {
    printf '%s' "$1" | tr '.' '/'
}

# Deploy to Nexus 2
deploy_to_nexus2() {
    local REPO=$1
    local GROUP_ID=$2
    local ARTIFACT_ID=$3
    local VERSION=$4
    local EXTENSION=$5
    local CONTENT=$6
    
    local ARTIFACT_PATH="$(group_to_path "$GROUP_ID")/$ARTIFACT_ID/$VERSION/$ARTIFACT_ID-$VERSION.$EXTENSION"
    local URL="$NEXUS2_URL/content/repositories/$REPO/$ARTIFACT_PATH"
    
    local STATUS=$(curl -s -o /dev/null -w "%{http_code}" \
        -u "$NEXUS2_USER:$NEXUS2_PASSWORD" \
        -X PUT \
        -H "Content-Type: application/octet-stream" \
        --data "$CONTENT" \
        "$URL")
    
    [ "$STATUS" == "201" ] || [ "$STATUS" == "200" ]
}

# Download from Nexus 2
download_from_nexus2() {
    local REPO=$1
    local GROUP_ID=$2
    local ARTIFACT_ID=$3
    local VERSION=$4
    local EXTENSION=$5
    
    local ARTIFACT_PATH="$(group_to_path "$GROUP_ID")/$ARTIFACT_ID/$VERSION/$ARTIFACT_ID-$VERSION.$EXTENSION"
    local URL="$NEXUS2_URL/content/repositories/$REPO/$ARTIFACT_PATH"
    
    curl -s "$URL"
}

# Push to Nexus 3 (direct PUT for snapshots)
push_to_nexus3() {
    local REPO=$1
    local GROUP_ID=$2
    local ARTIFACT_ID=$3
    local VERSION=$4
    local EXTENSION=$5
    local CONTENT=$6
    
    local ARTIFACT_PATH="$(group_to_path "$GROUP_ID")/$ARTIFACT_ID/$VERSION/$ARTIFACT_ID-$VERSION.$EXTENSION"
    local URL="$NEXUS3_URL/repository/$REPO/$ARTIFACT_PATH"
    
    local TEMP_FILE=$(mktemp)
    echo "$CONTENT" > "$TEMP_FILE"
    
    local STATUS=$(curl -s -o /dev/null -w "%{http_code}" \
        -u "$NEXUS3_USER:$NEXUS3_PASSWORD" \
        -X PUT \
        -H "Content-Type: application/octet-stream" \
        --data-binary "@$TEMP_FILE" \
        "$URL")
    
    rm -f "$TEMP_FILE"
    
    [ "$STATUS" == "201" ] || [ "$STATUS" == "200" ] || [ "$STATUS" == "204" ]
}

# Verify in Nexus 3
verify_in_nexus3() {
    local REPO=$1
    local GROUP_ID=$2
    local ARTIFACT_ID=$3
    local VERSION=$4
    local EXTENSION=$5
    
    local ARTIFACT_PATH="$(group_to_path "$GROUP_ID")/$ARTIFACT_ID/$VERSION/$ARTIFACT_ID-$VERSION.$EXTENSION"
    local URL="$NEXUS3_URL/repository/$REPO/$ARTIFACT_PATH"
    
    local STATUS=$(curl -s -o /dev/null -w "%{http_code}" "$URL")
    [ "$STATUS" == "200" ]
}

# Get content from Nexus 3
get_from_nexus3() {
    local REPO=$1
    local GROUP_ID=$2
    local ARTIFACT_ID=$3
    local VERSION=$4
    local EXTENSION=$5
    
    local ARTIFACT_PATH="$(group_to_path "$GROUP_ID")/$ARTIFACT_ID/$VERSION/$ARTIFACT_ID-$VERSION.$EXTENSION"
    local URL="$NEXUS3_URL/repository/$REPO/$ARTIFACT_PATH"
    
    curl -s "$URL"
}

echo ""
echo "╔══════════════════════════════════════════════════════════════╗"
echo "║     Comprehensive Snapshot & Concurrency Test Suite          ║"
echo "╚══════════════════════════════════════════════════════════════╝"
echo ""

# Check prerequisites
echo "Checking prerequisites..."
NEXUS2_STATUS=$(curl -s -o /dev/null -w "%{http_code}" "$NEXUS2_URL/service/local/status")
NEXUS3_STATUS=$(curl -s -o /dev/null -w "%{http_code}" "$NEXUS3_URL/service/rest/v1/status")

if [ "$NEXUS2_STATUS" != "200" ]; then
    echo "ERROR: Nexus 2 not available"
    exit 1
fi
if [ "$NEXUS3_STATUS" != "200" ]; then
    echo "ERROR: Nexus 3 not available"
    exit 1
fi
echo "   ✓ Nexus 2 and Nexus 3 are ready"

# ==========================================
# TEST 1: Multiple Snapshot Releases
# ==========================================
log_section "TEST 1: Multiple Releases of Same Snapshot Version"

SNAPSHOT_GROUP="com.test.snapshot"
SNAPSHOT_ARTIFACT="multi-release"
SNAPSHOT_VERSION="1.0-SNAPSHOT"

echo "   Testing 5 consecutive updates to the same SNAPSHOT..."

for i in {1..5}; do
    CONTENT="Snapshot release #$i - $TIMESTAMP - $(date +%H:%M:%S)"
    
    if deploy_to_nexus2 "snapshots" "$SNAPSHOT_GROUP" "$SNAPSHOT_ARTIFACT" "$SNAPSHOT_VERSION" "jar" "$CONTENT"; then
        log_pass "Release #$i deployed to Nexus 2"
    else
        log_fail "Release #$i failed to deploy to Nexus 2"
        continue
    fi
    
    # Sync to Nexus 3
    DOWNLOADED=$(download_from_nexus2 "snapshots" "$SNAPSHOT_GROUP" "$SNAPSHOT_ARTIFACT" "$SNAPSHOT_VERSION" "jar")
    
    if push_to_nexus3 "maven-snapshots" "$SNAPSHOT_GROUP" "$SNAPSHOT_ARTIFACT" "$SNAPSHOT_VERSION" "jar" "$DOWNLOADED"; then
        log_pass "Release #$i synced to Nexus 3"
    else
        log_fail "Release #$i failed to sync to Nexus 3"
        continue
    fi
    
    # Verify content accuracy
    NEXUS3_CONTENT=$(get_from_nexus3 "maven-snapshots" "$SNAPSHOT_GROUP" "$SNAPSHOT_ARTIFACT" "$SNAPSHOT_VERSION" "jar")
    
    if [ "$DOWNLOADED" == "$NEXUS3_CONTENT" ]; then
        log_pass "Release #$i content verified (accuracy: 100%)"
    else
        log_fail "Release #$i content mismatch!"
    fi
    
    sleep 1
done

# ==========================================
# TEST 2: Concurrent Snapshot Updates
# ==========================================
log_section "TEST 2: Concurrent Snapshot Updates (10 parallel)"

CONCURRENT_GROUP="com.test.concurrent"
CONCURRENT_ARTIFACT="parallel-test"
CONCURRENT_VERSION="2.0-SNAPSHOT"

echo "   Deploying 10 different artifacts concurrently..."

TEMP_DIR=$(mktemp -d)
PIDS=()

for i in {1..10}; do
    (
        ARTIFACT="artifact-$i"
        CONTENT="Concurrent artifact $i - $TIMESTAMP"
        
        if deploy_to_nexus2 "snapshots" "$CONCURRENT_GROUP" "$ARTIFACT" "$CONCURRENT_VERSION" "jar" "$CONTENT"; then
            echo "OK:deploy:$ARTIFACT" > "$TEMP_DIR/$i.result"
        else
            echo "FAIL:deploy:$ARTIFACT" > "$TEMP_DIR/$i.result"
        fi
    ) &
    PIDS+=($!)
done

# Wait for all deployments
for pid in "${PIDS[@]}"; do
    wait $pid
done

# Check results
DEPLOY_OK=0
DEPLOY_FAIL=0
for i in {1..10}; do
    RESULT=$(cat "$TEMP_DIR/$i.result" 2>/dev/null)
    if [[ "$RESULT" == OK:* ]]; then
        DEPLOY_OK=$((DEPLOY_OK+1))
    else
        DEPLOY_FAIL=$((DEPLOY_FAIL+1))
    fi
done

if [ $DEPLOY_OK -ge 8 ]; then
    log_pass "Concurrent deploy: $DEPLOY_OK/10 succeeded"
    PASSED=$((PASSED+1))
else
    log_fail "Concurrent deploy: Only $DEPLOY_OK/10 succeeded"
    FAILED=$((FAILED+1))
fi

# Now sync all to Nexus 3 concurrently
echo "   Syncing 10 artifacts to Nexus 3 concurrently..."

PIDS=()
for i in {1..10}; do
    (
        ARTIFACT="artifact-$i"
        DOWNLOADED=$(download_from_nexus2 "snapshots" "$CONCURRENT_GROUP" "$ARTIFACT" "$CONCURRENT_VERSION" "jar")
        
        if [ -n "$DOWNLOADED" ]; then
            if push_to_nexus3 "maven-snapshots" "$CONCURRENT_GROUP" "$ARTIFACT" "$CONCURRENT_VERSION" "jar" "$DOWNLOADED"; then
                echo "OK:sync:$ARTIFACT" > "$TEMP_DIR/sync-$i.result"
            else
                echo "FAIL:sync:$ARTIFACT" > "$TEMP_DIR/sync-$i.result"
            fi
        else
            echo "FAIL:download:$ARTIFACT" > "$TEMP_DIR/sync-$i.result"
        fi
    ) &
    PIDS+=($!)
done

for pid in "${PIDS[@]}"; do
    wait $pid
done

SYNC_OK=0
SYNC_FAIL=0
for i in {1..10}; do
    RESULT=$(cat "$TEMP_DIR/sync-$i.result" 2>/dev/null)
    if [[ "$RESULT" == OK:* ]]; then
        SYNC_OK=$((SYNC_OK+1))
    else
        SYNC_FAIL=$((SYNC_FAIL+1))
    fi
done

if [ $SYNC_OK -ge 8 ]; then
    log_pass "Concurrent sync: $SYNC_OK/10 succeeded"
    PASSED=$((PASSED+1))
else
    log_fail "Concurrent sync: Only $SYNC_OK/10 succeeded"
    FAILED=$((FAILED+1))
fi

rm -rf "$TEMP_DIR"

# ==========================================
# TEST 3: High Volume Snapshot Test (50 packages)
# ==========================================
log_section "TEST 3: High Volume Test (50 Snapshot Packages)"

VOLUME_GROUP="com.test.volume"
VOLUME_VERSION="3.0-SNAPSHOT"

echo "   Deploying 50 snapshots to Nexus 2..."

DEPLOY_SUCCESS=0
for i in {1..50}; do
    ARTIFACT="pkg-$i"
    CONTENT="Volume test package $i - $TIMESTAMP"
    
    if deploy_to_nexus2 "snapshots" "$VOLUME_GROUP" "$ARTIFACT" "$VOLUME_VERSION" "jar" "$CONTENT" 2>/dev/null; then
        DEPLOY_SUCCESS=$((DEPLOY_SUCCESS+1))
    fi
done

if [ $DEPLOY_SUCCESS -ge 45 ]; then
    log_pass "Deployed $DEPLOY_SUCCESS/50 packages to Nexus 2"
else
    log_fail "Only deployed $DEPLOY_SUCCESS/50 packages to Nexus 2"
fi

echo "   Syncing 50 snapshots to Nexus 3..."

SYNC_SUCCESS=0
for i in {1..50}; do
    ARTIFACT="pkg-$i"
    DOWNLOADED=$(download_from_nexus2 "snapshots" "$VOLUME_GROUP" "$ARTIFACT" "$VOLUME_VERSION" "jar" 2>/dev/null)
    
    if [ -n "$DOWNLOADED" ]; then
        if push_to_nexus3 "maven-snapshots" "$VOLUME_GROUP" "$ARTIFACT" "$VOLUME_VERSION" "jar" "$DOWNLOADED" 2>/dev/null; then
            SYNC_SUCCESS=$((SYNC_SUCCESS+1))
        fi
    fi
done

if [ $SYNC_SUCCESS -ge 45 ]; then
    log_pass "Synced $SYNC_SUCCESS/50 packages to Nexus 3"
else
    log_fail "Only synced $SYNC_SUCCESS/50 packages to Nexus 3"
fi

echo ""
echo "   Verifying content accuracy for 10 random samples..."

VERIFY_SUCCESS=0
for i in 5 12 23 31 42 8 17 29 38 47; do
    ARTIFACT="pkg-$i"
    ORIGINAL=$(download_from_nexus2 "snapshots" "$VOLUME_GROUP" "$ARTIFACT" "$VOLUME_VERSION" "jar" 2>/dev/null)
    SYNCED=$(get_from_nexus3 "maven-snapshots" "$VOLUME_GROUP" "$ARTIFACT" "$VOLUME_VERSION" "jar" 2>/dev/null)
    
    if [ "$ORIGINAL" == "$SYNCED" ] && [ -n "$ORIGINAL" ]; then
        VERIFY_SUCCESS=$((VERIFY_SUCCESS+1))
    fi
done

ACCURACY=$((VERIFY_SUCCESS * 10))
if [ $VERIFY_SUCCESS -ge 9 ]; then
    log_pass "Content accuracy: $ACCURACY% ($VERIFY_SUCCESS/10 samples)"
else
    log_fail "Content accuracy: $ACCURACY% ($VERIFY_SUCCESS/10 samples)"
fi

# ==========================================
# TEST 4: Rapid Redeploy Same Version
# ==========================================
log_section "TEST 4: Rapid Redeploy (10 updates in 5 seconds)"

RAPID_GROUP="com.test.rapid"
RAPID_ARTIFACT="rapid-artifact"
RAPID_VERSION="4.0-SNAPSHOT"

echo "   Rapid-fire updating same snapshot..."

START_TIME=$(date +%s)
RAPID_SUCCESS=0

for i in {1..10}; do
    CONTENT="Rapid update $i at $(date +%H:%M:%S.%N)"
    
    if deploy_to_nexus2 "snapshots" "$RAPID_GROUP" "$RAPID_ARTIFACT" "$RAPID_VERSION" "jar" "$CONTENT"; then
        RAPID_SUCCESS=$((RAPID_SUCCESS+1))
    fi
done

END_TIME=$(date +%s)
ELAPSED=$((END_TIME - START_TIME))

if [ $RAPID_SUCCESS -ge 8 ]; then
    log_pass "Rapid deploy: $RAPID_SUCCESS/10 in ${ELAPSED}s"
else
    log_fail "Rapid deploy: $RAPID_SUCCESS/10 in ${ELAPSED}s"
fi

# Final sync and verify
FINAL_CONTENT=$(download_from_nexus2 "snapshots" "$RAPID_GROUP" "$RAPID_ARTIFACT" "$RAPID_VERSION" "jar")
if push_to_nexus3 "maven-snapshots" "$RAPID_GROUP" "$RAPID_ARTIFACT" "$RAPID_VERSION" "jar" "$FINAL_CONTENT"; then
    log_pass "Final version synced to Nexus 3"
else
    log_fail "Final version sync failed"
fi

SYNCED_FINAL=$(get_from_nexus3 "maven-snapshots" "$RAPID_GROUP" "$RAPID_ARTIFACT" "$RAPID_VERSION" "jar")
if [ "$FINAL_CONTENT" == "$SYNCED_FINAL" ]; then
    log_pass "Final content verified correctly"
else
    log_fail "Final content mismatch"
fi

# ==========================================
# Summary
# ==========================================
echo ""
echo "╔══════════════════════════════════════════════════════════════╗"
echo "║                        TEST SUMMARY                          ║"
echo "╚══════════════════════════════════════════════════════════════╝"
echo ""
echo -e "   ${GREEN}Passed: $PASSED${NC}"
echo -e "   ${RED}Failed: $FAILED${NC}"
echo ""

TOTAL=$((PASSED + FAILED))
if [ $TOTAL -gt 0 ]; then
    SUCCESS_RATE=$((PASSED * 100 / TOTAL))
    echo -e "   Success Rate: ${SUCCESS_RATE}%"
fi
echo ""

if [ $FAILED -eq 0 ]; then
    echo -e "   ${GREEN}✓ ALL TESTS PASSED!${NC}"
    exit 0
else
    echo -e "   ${YELLOW}⚠ SOME TESTS FAILED${NC}"
    exit 1
fi
