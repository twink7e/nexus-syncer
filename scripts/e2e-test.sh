#!/bin/bash
# Comprehensive End-to-End Test Script for Nexus Syncer
# Tests multiple scenarios: Release, Snapshot, different artifact types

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
NC='\033[0m' # No Color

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

# Convert groupId to path without introducing backslashes
group_to_path() {
    printf '%s' "$1" | tr '.' '/'
}

# Function to deploy artifact to Nexus 2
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
    
    if [ "$STATUS" == "201" ] || [ "$STATUS" == "200" ]; then
        return 0
    else
        return 1
    fi
}

# Function to verify artifact in Nexus 2
verify_in_nexus2() {
    local REPO=$1
    local GROUP_ID=$2
    local ARTIFACT_ID=$3
    local VERSION=$4
    local EXTENSION=$5
    
    local ARTIFACT_PATH="$(group_to_path "$GROUP_ID")/$ARTIFACT_ID/$VERSION/$ARTIFACT_ID-$VERSION.$EXTENSION"
    local URL="$NEXUS2_URL/content/repositories/$REPO/$ARTIFACT_PATH"
    
    local STATUS=$(curl -s -o /dev/null -w "%{http_code}" "$URL")
    [ "$STATUS" == "200" ]
}

# Function to download from Nexus 2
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

# Function to push to Nexus 3
push_to_nexus3() {
    local REPO=$1
    local GROUP_ID=$2
    local ARTIFACT_ID=$3
    local VERSION=$4
    local EXTENSION=$5
    local CONTENT=$6
    
    local TEMP_FILE=$(mktemp)
    echo "$CONTENT" > "$TEMP_FILE"
    
    # Check if this is a SNAPSHOT version - use direct PUT instead of component API
    if [[ "$VERSION" == *"SNAPSHOT"* ]]; then
        local ARTIFACT_PATH="$(group_to_path "$GROUP_ID")/$ARTIFACT_ID/$VERSION/$ARTIFACT_ID-$VERSION.$EXTENSION"
        local URL="$NEXUS3_URL/repository/$REPO/$ARTIFACT_PATH"
        
        local STATUS=$(curl -s -o /dev/null -w "%{http_code}" \
            -u "$NEXUS3_USER:$NEXUS3_PASSWORD" \
            -X PUT \
            -H "Content-Type: application/octet-stream" \
            --data-binary "@$TEMP_FILE" \
            "$URL")
        
        rm -f "$TEMP_FILE"
        
        if [ "$STATUS" == "201" ] || [ "$STATUS" == "200" ] || [ "$STATUS" == "204" ]; then
            return 0
        else
            return 1
        fi
    else
        # For release versions, use component API
        local STATUS=$(curl -s -o /dev/null -w "%{http_code}" \
            -u "$NEXUS3_USER:$NEXUS3_PASSWORD" \
            -X POST \
            -F "maven2.groupId=$GROUP_ID" \
            -F "maven2.artifactId=$ARTIFACT_ID" \
            -F "maven2.version=$VERSION" \
            -F "maven2.asset1=@$TEMP_FILE;type=application/octet-stream" \
            -F "maven2.asset1.extension=$EXTENSION" \
            "$NEXUS3_URL/service/rest/v1/components?repository=$REPO")
        
        rm -f "$TEMP_FILE"
        
        if [ "$STATUS" == "204" ] || [ "$STATUS" == "201" ]; then
            return 0
        else
            return 1
        fi
    fi
}

# Function to verify in Nexus 3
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

echo "=========================================="
echo "   Comprehensive Nexus Syncer E2E Tests"
echo "=========================================="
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
echo ""

# ==========================================
# TEST 1: Release JAR Artifact
# ==========================================
echo "----------------------------------------"
echo "TEST 1: Release JAR Artifact"
echo "----------------------------------------"

GROUP_ID="com.test.release"
ARTIFACT_ID="my-library"
VERSION="1.0.$TIMESTAMP"
CONTENT="Release JAR content - $TIMESTAMP"

echo "   Artifact: $GROUP_ID:$ARTIFACT_ID:$VERSION"

if deploy_to_nexus2 "releases" "$GROUP_ID" "$ARTIFACT_ID" "$VERSION" "jar" "$CONTENT"; then
    log_pass "Deployed JAR to Nexus 2 releases"
else
    log_fail "Failed to deploy JAR to Nexus 2"
fi

if verify_in_nexus2 "releases" "$GROUP_ID" "$ARTIFACT_ID" "$VERSION" "jar"; then
    log_pass "Verified JAR in Nexus 2"
else
    log_fail "JAR not found in Nexus 2"
fi

DOWNLOADED=$(download_from_nexus2 "releases" "$GROUP_ID" "$ARTIFACT_ID" "$VERSION" "jar")
if [ -n "$DOWNLOADED" ]; then
    log_pass "Downloaded JAR from Nexus 2 (${#DOWNLOADED} bytes)"
else
    log_fail "Failed to download JAR"
fi

if push_to_nexus3 "maven-releases" "$GROUP_ID" "$ARTIFACT_ID" "$VERSION" "jar" "$DOWNLOADED"; then
    log_pass "Pushed JAR to Nexus 3"
else
    log_fail "Failed to push JAR to Nexus 3"
fi

if verify_in_nexus3 "maven-releases" "$GROUP_ID" "$ARTIFACT_ID" "$VERSION" "jar"; then
    log_pass "Verified JAR in Nexus 3"
else
    log_fail "JAR not found in Nexus 3"
fi
echo ""

# ==========================================
# TEST 2: Release POM Artifact
# ==========================================
echo "----------------------------------------"
echo "TEST 2: Release POM Artifact"
echo "----------------------------------------"

POM_CONTENT="<?xml version=\"1.0\"?><project><groupId>$GROUP_ID</groupId><artifactId>$ARTIFACT_ID</artifactId><version>$VERSION</version></project>"

if deploy_to_nexus2 "releases" "$GROUP_ID" "$ARTIFACT_ID" "$VERSION" "pom" "$POM_CONTENT"; then
    log_pass "Deployed POM to Nexus 2 releases"
else
    log_fail "Failed to deploy POM to Nexus 2"
fi

if verify_in_nexus2 "releases" "$GROUP_ID" "$ARTIFACT_ID" "$VERSION" "pom"; then
    log_pass "Verified POM in Nexus 2"
else
    log_fail "POM not found in Nexus 2"
fi
echo ""

# ==========================================
# TEST 3: Snapshot JAR Artifact
# ==========================================
echo "----------------------------------------"
echo "TEST 3: Snapshot JAR Artifact"
echo "----------------------------------------"

SNAPSHOT_GROUP="com.test.snapshot"
SNAPSHOT_ARTIFACT="snapshot-lib"
SNAPSHOT_VERSION="2.0-SNAPSHOT"
SNAPSHOT_CONTENT="Snapshot JAR content - $TIMESTAMP"

echo "   Artifact: $SNAPSHOT_GROUP:$SNAPSHOT_ARTIFACT:$SNAPSHOT_VERSION"

if deploy_to_nexus2 "snapshots" "$SNAPSHOT_GROUP" "$SNAPSHOT_ARTIFACT" "$SNAPSHOT_VERSION" "jar" "$SNAPSHOT_CONTENT"; then
    log_pass "Deployed Snapshot JAR to Nexus 2"
else
    log_fail "Failed to deploy Snapshot JAR to Nexus 2"
fi

if verify_in_nexus2 "snapshots" "$SNAPSHOT_GROUP" "$SNAPSHOT_ARTIFACT" "$SNAPSHOT_VERSION" "jar"; then
    log_pass "Verified Snapshot JAR in Nexus 2"
else
    log_fail "Snapshot JAR not found in Nexus 2"
fi

SNAPSHOT_DOWNLOADED=$(download_from_nexus2 "snapshots" "$SNAPSHOT_GROUP" "$SNAPSHOT_ARTIFACT" "$SNAPSHOT_VERSION" "jar")
if [ -n "$SNAPSHOT_DOWNLOADED" ]; then
    log_pass "Downloaded Snapshot JAR (${#SNAPSHOT_DOWNLOADED} bytes)"
else
    log_fail "Failed to download Snapshot JAR"
fi

if push_to_nexus3 "maven-snapshots" "$SNAPSHOT_GROUP" "$SNAPSHOT_ARTIFACT" "$SNAPSHOT_VERSION" "jar" "$SNAPSHOT_DOWNLOADED"; then
    log_pass "Pushed Snapshot JAR to Nexus 3"
else
    log_fail "Failed to push Snapshot JAR to Nexus 3"
fi

if verify_in_nexus3 "maven-snapshots" "$SNAPSHOT_GROUP" "$SNAPSHOT_ARTIFACT" "$SNAPSHOT_VERSION" "jar"; then
    log_pass "Verified Snapshot JAR in Nexus 3"
else
    log_fail "Snapshot JAR not found in Nexus 3"
fi
echo ""

# ==========================================
# TEST 4: Release WAR Artifact
# ==========================================
echo "----------------------------------------"
echo "TEST 4: Release WAR Artifact"
echo "----------------------------------------"

WAR_GROUP="com.test.webapp"
WAR_ARTIFACT="my-webapp"
WAR_VERSION="3.0.$TIMESTAMP"
WAR_CONTENT="WAR file content - $TIMESTAMP"

echo "   Artifact: $WAR_GROUP:$WAR_ARTIFACT:$WAR_VERSION"

if deploy_to_nexus2 "releases" "$WAR_GROUP" "$WAR_ARTIFACT" "$WAR_VERSION" "war" "$WAR_CONTENT"; then
    log_pass "Deployed WAR to Nexus 2"
else
    log_fail "Failed to deploy WAR to Nexus 2"
fi

if verify_in_nexus2 "releases" "$WAR_GROUP" "$WAR_ARTIFACT" "$WAR_VERSION" "war"; then
    log_pass "Verified WAR in Nexus 2"
else
    log_fail "WAR not found in Nexus 2"
fi

WAR_DOWNLOADED=$(download_from_nexus2 "releases" "$WAR_GROUP" "$WAR_ARTIFACT" "$WAR_VERSION" "war")
if push_to_nexus3 "maven-releases" "$WAR_GROUP" "$WAR_ARTIFACT" "$WAR_VERSION" "war" "$WAR_DOWNLOADED"; then
    log_pass "Pushed WAR to Nexus 3"
else
    log_fail "Failed to push WAR to Nexus 3"
fi

if verify_in_nexus3 "maven-releases" "$WAR_GROUP" "$WAR_ARTIFACT" "$WAR_VERSION" "war"; then
    log_pass "Verified WAR in Nexus 3"
else
    log_fail "WAR not found in Nexus 3"
fi
echo ""

# ==========================================
# TEST 5: Multiple Artifacts (JAR + Sources + Javadoc)
# ==========================================
echo "----------------------------------------"
echo "TEST 5: Multiple Artifacts (JAR + Sources + Javadoc)"
echo "----------------------------------------"

MULTI_GROUP="com.test.multi"
MULTI_ARTIFACT="complete-lib"
MULTI_VERSION="4.0.$TIMESTAMP"

echo "   Artifact: $MULTI_GROUP:$MULTI_ARTIFACT:$MULTI_VERSION"

# Main JAR
if deploy_to_nexus2 "releases" "$MULTI_GROUP" "$MULTI_ARTIFACT" "$MULTI_VERSION" "jar" "Main JAR - $TIMESTAMP"; then
    log_pass "Deployed main JAR"
else
    log_fail "Failed to deploy main JAR"
fi

# Sources JAR (with classifier)
SOURCES_PATH="$(group_to_path "$MULTI_GROUP")/$MULTI_ARTIFACT/$MULTI_VERSION/$MULTI_ARTIFACT-$MULTI_VERSION-sources.jar"
SOURCES_URL="$NEXUS2_URL/content/repositories/releases/$SOURCES_PATH"
if curl -s -o /dev/null -w "%{http_code}" -u "$NEXUS2_USER:$NEXUS2_PASSWORD" -X PUT -H "Content-Type: application/java-archive" --data "Sources JAR - $TIMESTAMP" "$SOURCES_URL" | grep -qE "20[01]"; then
    log_pass "Deployed sources JAR"
else
    log_fail "Failed to deploy sources JAR"
fi

# Javadoc JAR (with classifier)
JAVADOC_PATH="$(group_to_path "$MULTI_GROUP")/$MULTI_ARTIFACT/$MULTI_VERSION/$MULTI_ARTIFACT-$MULTI_VERSION-javadoc.jar"
JAVADOC_URL="$NEXUS2_URL/content/repositories/releases/$JAVADOC_PATH"
if curl -s -o /dev/null -w "%{http_code}" -u "$NEXUS2_USER:$NEXUS2_PASSWORD" -X PUT -H "Content-Type: application/java-archive" --data "Javadoc JAR - $TIMESTAMP" "$JAVADOC_URL" | grep -qE "20[01]"; then
    log_pass "Deployed javadoc JAR"
else
    log_fail "Failed to deploy javadoc JAR"
fi

# Verify all in Nexus 2
if verify_in_nexus2 "releases" "$MULTI_GROUP" "$MULTI_ARTIFACT" "$MULTI_VERSION" "jar"; then
    log_pass "Verified main JAR in Nexus 2"
fi

SOURCES_VERIFY=$(curl -s -o /dev/null -w "%{http_code}" "$SOURCES_URL")
if [ "$SOURCES_VERIFY" == "200" ]; then
    log_pass "Verified sources JAR in Nexus 2"
fi

JAVADOC_VERIFY=$(curl -s -o /dev/null -w "%{http_code}" "$JAVADOC_URL")
if [ "$JAVADOC_VERIFY" == "200" ]; then
    log_pass "Verified javadoc JAR in Nexus 2"
fi
echo ""

# ==========================================
# TEST 6: Deep Package Structure
# ==========================================
echo "----------------------------------------"
echo "TEST 6: Deep Package Structure"
echo "----------------------------------------"

DEEP_GROUP="io.github.company.project.module.submodule"
DEEP_ARTIFACT="deep-artifact"
DEEP_VERSION="5.0.$TIMESTAMP"
DEEP_CONTENT="Deep package content - $TIMESTAMP"

echo "   Artifact: $DEEP_GROUP:$DEEP_ARTIFACT:$DEEP_VERSION"

if deploy_to_nexus2 "releases" "$DEEP_GROUP" "$DEEP_ARTIFACT" "$DEEP_VERSION" "jar" "$DEEP_CONTENT"; then
    log_pass "Deployed deep package JAR to Nexus 2"
else
    log_fail "Failed to deploy deep package JAR"
fi

if verify_in_nexus2 "releases" "$DEEP_GROUP" "$DEEP_ARTIFACT" "$DEEP_VERSION" "jar"; then
    log_pass "Verified deep package JAR in Nexus 2"
else
    log_fail "Deep package JAR not found in Nexus 2"
fi

DEEP_DOWNLOADED=$(download_from_nexus2 "releases" "$DEEP_GROUP" "$DEEP_ARTIFACT" "$DEEP_VERSION" "jar")
if push_to_nexus3 "maven-releases" "$DEEP_GROUP" "$DEEP_ARTIFACT" "$DEEP_VERSION" "jar" "$DEEP_DOWNLOADED"; then
    log_pass "Pushed deep package JAR to Nexus 3"
else
    log_fail "Failed to push deep package JAR to Nexus 3"
fi

if verify_in_nexus3 "maven-releases" "$DEEP_GROUP" "$DEEP_ARTIFACT" "$DEEP_VERSION" "jar"; then
    log_pass "Verified deep package JAR in Nexus 3"
else
    log_fail "Deep package JAR not found in Nexus 3"
fi
echo ""

# ==========================================
# Summary
# ==========================================
echo "=========================================="
echo "   TEST SUMMARY"
echo "=========================================="
echo ""
echo -e "   ${GREEN}Passed: $PASSED${NC}"
echo -e "   ${RED}Failed: $FAILED${NC}"
echo ""

if [ $FAILED -eq 0 ]; then
    echo -e "   ${GREEN}✓ ALL TESTS PASSED!${NC}"
    exit 0
else
    echo -e "   ${RED}✗ SOME TESTS FAILED${NC}"
    exit 1
fi
