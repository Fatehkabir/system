# Exam Workspace PostgreSQL Setup Guide

## 1. Prerequisites
- PostgreSQL 12+ (e.g., PostgreSQL 15, 16, or 17).
- Can be installed on the teacher's PC, a local lab server, or a cloud server (AWS RDS, Supabase, Neon, Render, VPS).

---

## 2. Create the Database & User

Open your PostgreSQL command line (`psql`) or pgAdmin on your server and execute:

```sql
CREATE DATABASE examworkspace;
CREATE USER examuser WITH ENCRYPTED PASSWORD 'StrongPassword123!';
GRANT ALL PRIVILEGES ON DATABASE examworkspace TO examuser;
\c examworkspace
GRANT ALL ON SCHEMA public TO examuser;
```

---

## 3. Configuring PostgreSQL for Multi-PC Access (LAN or Cloud)

If running PostgreSQL on a central machine (e.g., Teacher's PC or Lab Server) for students to connect:

1. **Edit `postgresql.conf`**:
   Change `listen_addresses`:
   ```properties
   listen_addresses = '*'
   ```

2. **Edit `pg_hba.conf`**:
   Allow connections from your local subnet (or specific student IP range):
   ```properties
   # host  DATABASE        USER            ADDRESS                 METHOD
   host    examworkspace   examuser        192.168.1.0/24          scram-sha-256
   # Or for open access across networks:
   host    examworkspace   examuser        0.0.0.0/0               scram-sha-256
   ```

3. **Allow Port 5432 in Windows Firewall**:
   Run in PowerShell as Administrator on the DB host machine:
   ```powershell
   New-NetFirewallRule -DisplayName "PostgreSQL 5432" -Direction Inbound -LocalPort 5432 -Protocol TCP -Action Allow
   ```

4. Restart PostgreSQL service:
   ```powershell
   Restart-Service postgresql*
   ```

---

## 4. Connecting the App to PostgreSQL

You have 3 easy ways to tell the app to use PostgreSQL instead of local H2:

### Method A: Configuration File (`db.properties`) [Recommended]
Place a `db.properties` file in `~/.examworkspace/db.properties` (or the folder configured by `examworkspace.dataDir`):

```properties
db.url=jdbc:postgresql://<SERVER_IP_OR_HOSTNAME>:5432/examworkspace
db.user=examuser
db.password=StrongPassword123!
```

### Method B: Environment Variables
Set these on the PCs before launching the application:
```bash
set EXAMWORKSPACE_DB_URL=jdbc:postgresql://<SERVER_IP_OR_HOSTNAME>:5432/examworkspace
set EXAMWORKSPACE_DB_USER=examuser
set EXAMWORKSPACE_DB_PASSWORD=StrongPassword123!
```

### Method C: Java System Properties
Pass directly to Java at startup:
```bash
java -Dexamworkspace.db.url=jdbc:postgresql://<SERVER_IP_OR_HOSTNAME>:5432/examworkspace \
     -Dexamworkspace.db.user=examuser \
     -Dexamworkspace.db.password=StrongPassword123! \
     -jar exam-workspace.jar
```

*(Note: If no PostgreSQL configuration is supplied, the application automatically falls back to the embedded H2 database for offline standalone development).*
