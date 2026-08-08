# Setting Up PostgreSQL on Docker Desktop (Fresh Install)

A step-by-step guide to installing and running PostgreSQL via Docker Desktop's GUI, including common pitfalls and fixes.

---

## Prerequisites

- Docker Desktop installed and running
- Basic familiarity with Docker Desktop's UI (Images, Containers, Volumes tabs)

---

## Step 1: Pull the PostgreSQL Image

1. Open **Docker Desktop**
2. Go to the **Images** tab (left sidebar)
3. Click **Search / Pull**, or use the top search bar → type `postgres`
4. Select the **official `postgres`** image
5. **Important:** Explicitly choose tag **`16`** (not `latest`)
    - As of Postgres 18, the image changed its internal data directory layout (`pg_ctlcluster`-style, major-version-specific paths). This breaks the "mount volume directly at `/var/lib/postgresql/data`" pattern most guides (and this one) use.
    - Postgres 16 is stable, widely compatible, and avoids this issue entirely for a standard dev setup.
6. Click **Pull**

---

## Step 2: Run the Container

1. Go to the **Images** tab → find `postgres:16` → click the **Run** button (▶️)
2. Click **"Optional settings"** to expand the configuration dialog
3. Fill in the following:

| Field | Value |
|---|---|
| **Container name** | `paypulse-postgres` (or your project name) |
| **Host port** | `5432` |
| **Container port** | `5432` |
| **Volume — Host path** | e.g. `/Users/<you>/docker-volumes/paypulse-pg` |
| **Volume — Container path** | `/var/lib/postgresql/data` |

4. Add **Environment Variables** (click "+" for each):

| Key | Value |
|---|---|
| `POSTGRES_DB` | `paypulse_user_db` (double-check spelling — see pitfall below) |
| `POSTGRES_USER` | `paypulse` |
| `POSTGRES_PASSWORD` | `paypulse123` |

5. Click **Run**

> ⚠️ **Pitfall — double-check your DB name.** The `POSTGRES_DB` value you enter here is the *exact* database name created on first boot. A typo (or accidentally entering it into the wrong field) means you'll be connecting to a different DB name than you expect later. Verify it now rather than debugging a "database does not exist" error afterward.

---

## Step 3: Verify the Container Is Running

1. Go to the **Containers** tab
2. Confirm `paypulse-postgres` shows a green **"Running"** status
3. Confirm the port mapping shows `5432:5432`

---

## Step 4: Connect via Docker Desktop's Built-in Terminal

1. Click on the running container (`paypulse-postgres`) to open its details
2. Go to the **"Exec"** tab — this opens a terminal *inside* the container
3. Connect to Postgres:

```bash
psql -U paypulse -d paypulse_user_db
```

- If you get `FATAL: database "..." does not exist`, it means the DB name doesn't match what you set in `POSTGRES_DB`. Try `\l` (after connecting to the default `postgres` db) to list actual databases:
```bash
psql -U paypulse -d postgres
```
```sql
\l
```

---

## Step 5: Run a Dummy Query

Once connected (prompt shows `paypulse_user_db=#`):

```sql
SELECT 'hello';
```

Expected output: