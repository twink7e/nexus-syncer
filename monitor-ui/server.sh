#!/bin/bash
# Simple HTTP server that provides monitoring data from SQLite
# Usage: ./monitor-server.sh <db_path> [port]

DB_PATH="${1:-/tmp/syncer-queue.db}"
PORT="${2:-8888}"

echo "Starting Nexus Syncer Monitor Server..."
echo "Database: $DB_PATH"
echo "Port: $PORT"
echo ""
echo "Open http://localhost:$PORT in your browser"
echo "Press Ctrl+C to stop"

# Create temp directory for API responses
mkdir -p /tmp/nexus-monitor

# Function to get stats JSON
get_stats() {
    if [ ! -f "$DB_PATH" ]; then
        echo '{"error": "Database not found"}'
        return
    fi
    
    PENDING=$(sqlite3 "$DB_PATH" "SELECT COUNT(*) FROM sync_queue WHERE status='pending'" 2>/dev/null || echo "0")
    PROCESSING=$(sqlite3 "$DB_PATH" "SELECT COUNT(*) FROM sync_queue WHERE status='processing'" 2>/dev/null || echo "0")
    DLQ=$(sqlite3 "$DB_PATH" "SELECT COUNT(*) FROM dlq" 2>/dev/null || echo "0")
    
    # Get recent tasks
    TASKS=$(sqlite3 -json "$DB_PATH" "
        SELECT repository_id, path, status 
        FROM sync_queue 
        ORDER BY 
            CASE status 
                WHEN 'processing' THEN 1 
                WHEN 'pending' THEN 2 
                ELSE 3 
            END,
            timestamp ASC 
        LIMIT 10
    " 2>/dev/null || echo "[]")
    
    cat << EOF
{
    "pending": $PENDING,
    "processing": $PROCESSING,
    "completed": 0,
    "failed": 0,
    "dlq": $DLQ,
    "tasks": $TASKS,
    "timestamp": "$(date -Iseconds)"
}
EOF
}

# Simple HTTP server using netcat
while true; do
    STATS=$(get_stats)
    
    # Create response
    RESPONSE="HTTP/1.1 200 OK
Content-Type: application/json
Access-Control-Allow-Origin: *
Access-Control-Allow-Methods: GET
Connection: close

$STATS"

    echo "$RESPONSE" | nc -l -p $PORT -q 1 2>/dev/null || \
    echo "$RESPONSE" | nc -l $PORT 2>/dev/null || \
    { echo "Error: netcat not available"; exit 1; }
done
