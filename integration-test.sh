#!/bin/bash
# Integration test: Deploy 10 release + 10 snapshot packages to local Docker Nexus 2
# and verify sync status via console

set -e

# Required env: NEXUS2_USER, NEXUS2_PASSWORD. Optional: NEXUS2_URL.
NEXUS2_URL="${NEXUS2_URL:-http://localhost:8181/nexus}"
: "${NEXUS2_USER:?Set NEXUS2_USER}"
: "${NEXUS2_PASSWORD:?Set NEXUS2_PASSWORD}"

# Colors
GREEN='\033[0;32m'
RED='\033[0;31m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m'

echo -e "${GREEN}========================================${NC}"
echo -e "${GREEN}  Nexus 2 Syncer Integration Test${NC}"
echo -e "${GREEN}  Deploy 10 release + 10 snapshot pkgs${NC}"
echo -e "${GREEN}========================================${NC}"

# Check Nexus 2 is running
echo -e "\n${YELLOW}0. Checking Nexus 2 connectivity...${NC}"
if ! curl -s -u "$NEXUS2_USER:$NEXUS2_PASSWORD" "${NEXUS2_URL}/service/local/status" > /dev/null 2>&1; then
    # Try with /nexus prefix
    if ! curl -s -u "$NEXUS2_USER:$NEXUS2_PASSWORD" "${NEXUS2_URL}/service/local/syncer/status" > /dev/null 2>&1; then
        echo -e "${RED}Error: Cannot connect to Nexus 2 at ${NEXUS2_URL}${NC}"
        exit 1
    fi
fi
echo -e "${GREEN}✓ Nexus 2 is accessible${NC}"

# Check initial status
echo -e "\n${YELLOW}1. Initial sync status:${NC}"
curl -s -u "$NEXUS2_USER:$NEXUS2_PASSWORD" "${NEXUS2_URL}/service/local/syncer/status" | python3 -m json.tool 2>/dev/null || \
curl -s -u "$NEXUS2_USER:$NEXUS2_PASSWORD" "${NEXUS2_URL}/service/local/syncer/status"

# Create temp directory
TEMP_DIR=$(mktemp -d)
trap "rm -rf $TEMP_DIR" EXIT

# Create a simple JAR file
mkdir -p "$TEMP_DIR/com/test/integration"
echo "public class TestClass { public static final String VERSION = \"1.0\"; }" > "$TEMP_DIR/com/test/integration/TestClass.java"
cd "$TEMP_DIR"
jar cf test-artifact.jar com
cd - > /dev/null

# Function to deploy artifact
deploy_artifact() {
    local repo=$1
    local version=$2
    local artifact_id="syncer-integration-test"
    local group_path="com/test"
    
    local jar_url="${NEXUS2_URL}/content/repositories/${repo}/${group_path}/${artifact_id}/${version}/${artifact_id}-${version}.jar"
    
    # Deploy JAR
    http_code=$(curl -s -o /dev/null -w "%{http_code}" \
        -u "${NEXUS2_USER}:${NEXUS2_PASSWORD}" \
        --upload-file "$TEMP_DIR/test-artifact.jar" \
        "$jar_url")
    
    if [ "$http_code" = "201" ] || [ "$http_code" = "200" ]; then
        echo -e "  ${GREEN}✓ ${repo}:${version}${NC}"
        return 0
    else
        echo -e "  ${RED}✗ ${repo}:${version} (HTTP $http_code)${NC}"
        return 1
    fi
}

echo -e "\n${YELLOW}2. Deploying 10 SNAPSHOT packages...${NC}"
TIMESTAMP=$(date +%s)
for i in $(seq 1 10); do
    deploy_artifact "snapshots" "1.0.${TIMESTAMP}-${i}-SNAPSHOT"
done

echo -e "\n${YELLOW}3. Deploying 10 RELEASE packages...${NC}"
for i in $(seq 1 10); do
    deploy_artifact "releases" "1.0.${TIMESTAMP}.${i}"
done

echo -e "\n${YELLOW}4. Waiting 5 seconds for sync processing...${NC}"
sleep 5

echo -e "\n${YELLOW}5. Current sync status:${NC}"
curl -s -u "$NEXUS2_USER:$NEXUS2_PASSWORD" "${NEXUS2_URL}/service/local/syncer/status" | python3 -m json.tool 2>/dev/null || \
curl -s -u "$NEXUS2_USER:$NEXUS2_PASSWORD" "${NEXUS2_URL}/service/local/syncer/status"

echo -e "\n${GREEN}========================================${NC}"
echo -e "${GREEN}  Integration Test Complete!${NC}"
echo -e "${GREEN}========================================${NC}"
echo -e "\nOpen console to see sync progress:"
echo -e "${BLUE}  ${NEXUS2_URL}/service/local/syncer/console${NC}"
echo -e "\nMonitor status with:"
echo -e "${BLUE}  watch -n 2 'curl -s -u <user>:<password> ${NEXUS2_URL}/service/local/syncer/status'${NC}"
