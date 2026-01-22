#!/bin/bash
# Test script to deploy artifacts to Nexus 2 and trigger the syncer plugin
# Usage: ./test-deploy.sh

set -e

## Required env: NEXUS2_USER, NEXUS2_PASSWORD. Optional: NEXUS2_URL, NEXUS2_SSH_HOST.
NEXUS2_URL="${NEXUS2_URL:-http://localhost:8181/nexus}"
: "${NEXUS2_USER:?Set NEXUS2_USER}"
: "${NEXUS2_PASSWORD:?Set NEXUS2_PASSWORD}"
NEXUS2_SSH_HOST="${NEXUS2_SSH_HOST:-}"

# Colors
GREEN='\033[0;32m'
RED='\033[0;31m'
YELLOW='\033[1;33m'
NC='\033[0m'

echo -e "${GREEN}========================================${NC}"
echo -e "${GREEN}  Nexus 2 Syncer Plugin Test${NC}"
echo -e "${GREEN}========================================${NC}"

# Generate unique version based on timestamp
TIMESTAMP=$(date +%s)
SNAPSHOT_VERSION="1.0.${TIMESTAMP}-SNAPSHOT"
RELEASE_VERSION="1.0.${TIMESTAMP}"

# Create temp directory for test artifacts
TEMP_DIR=$(mktemp -d)
trap "rm -rf $TEMP_DIR" EXIT

echo -e "\n${YELLOW}1. Creating test artifacts...${NC}"

# Create a simple JAR file
mkdir -p "$TEMP_DIR/com/test/mylib"
echo "public class MyLib { public static String VERSION = \"$RELEASE_VERSION\"; }" > "$TEMP_DIR/com/test/mylib/MyLib.java"
cd "$TEMP_DIR"
jar cf test-lib.jar com
cd - > /dev/null

# Create POM files
cat > "$TEMP_DIR/snapshot-pom.xml" << EOF
<?xml version="1.0" encoding="UTF-8"?>
<project>
  <modelVersion>4.0.0</modelVersion>
  <groupId>com.test</groupId>
  <artifactId>syncer-test-lib</artifactId>
  <version>${SNAPSHOT_VERSION}</version>
  <packaging>jar</packaging>
</project>
EOF

cat > "$TEMP_DIR/release-pom.xml" << EOF
<?xml version="1.0" encoding="UTF-8"?>
<project>
  <modelVersion>4.0.0</modelVersion>
  <groupId>com.test</groupId>
  <artifactId>syncer-test-lib</artifactId>
  <version>${RELEASE_VERSION}</version>
  <packaging>jar</packaging>
</project>
EOF

echo -e "  Created: test-lib.jar"
echo -e "  Snapshot version: ${SNAPSHOT_VERSION}"
echo -e "  Release version: ${RELEASE_VERSION}"

# Function to deploy to Nexus 2
deploy_artifact() {
    local repo=$1
    local group_path=$2
    local artifact_id=$3
    local version=$4
    local file=$5
    local extension=$6
    
    local url="${NEXUS2_URL}/content/repositories/${repo}/${group_path}/${artifact_id}/${version}/${artifact_id}-${version}.${extension}"
    
    echo -e "  Deploying to: ${url}"
    
    http_code=$(curl -s -o /dev/null -w "%{http_code}" \
        -u "${NEXUS2_USER}:${NEXUS2_PASSWORD}" \
        --upload-file "$file" \
        "$url")
    
    if [ "$http_code" = "201" ] || [ "$http_code" = "200" ]; then
        echo -e "  ${GREEN}✓ Success (HTTP $http_code)${NC}"
        return 0
    else
        echo -e "  ${RED}✗ Failed (HTTP $http_code)${NC}"
        return 1
    fi
}

echo -e "\n${YELLOW}2. Deploying SNAPSHOT artifact...${NC}"
deploy_artifact "snapshots" "com/test" "syncer-test-lib" "$SNAPSHOT_VERSION" "$TEMP_DIR/test-lib.jar" "jar"
deploy_artifact "snapshots" "com/test" "syncer-test-lib" "$SNAPSHOT_VERSION" "$TEMP_DIR/snapshot-pom.xml" "pom"

echo -e "\n${YELLOW}3. Deploying RELEASE artifact...${NC}"
deploy_artifact "releases" "com/test" "syncer-test-lib" "$RELEASE_VERSION" "$TEMP_DIR/test-lib.jar" "jar"
deploy_artifact "releases" "com/test" "syncer-test-lib" "$RELEASE_VERSION" "$TEMP_DIR/release-pom.xml" "pom"

echo -e "\n${YELLOW}4. Checking Nexus 2 logs for sync events...${NC}"
echo -e "  Run on Nexus 2 server:"
if [[ -n "$NEXUS2_SSH_HOST" ]]; then
    echo -e "  ${GREEN}ssh ${NEXUS2_SSH_HOST} 'tail -20 /data/sonatype-work/nexus/logs/nexus.log | grep -i syncer'${NC}"
else
    echo -e "  ${GREEN}ssh <nexus2-host> 'tail -20 /data/sonatype-work/nexus/logs/nexus.log | grep -i syncer'${NC}"
fi

echo -e "\n${YELLOW}5. Verifying deployed artifacts...${NC}"
echo -e "  Snapshot: ${NEXUS2_URL}/content/repositories/snapshots/com/test/syncer-test-lib/${SNAPSHOT_VERSION}/"
echo -e "  Release:  ${NEXUS2_URL}/content/repositories/releases/com/test/syncer-test-lib/${RELEASE_VERSION}/"

echo -e "\n${GREEN}========================================${NC}"
echo -e "${GREEN}  Test deployment complete!${NC}"
echo -e "${GREEN}========================================${NC}"
echo -e "\nNote: To see sync activity, check:"
echo -e "  1. Nexus 2 logs: /data/sonatype-work/nexus/logs/nexus.log"
echo -e "  2. SQLite queue: /sonatype-work/syncer/queue.db"
echo -e "\nTo configure which repositories to monitor, create:"
echo -e "  /data/sonatype-work/nexus/conf/syncer-config.yaml"
