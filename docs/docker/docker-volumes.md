# Docker Volumes Explained: Host Path vs Container Path

A quick reference on how Docker volume mounts work, using the PayPulse Postgres setup as an example.

---

## The Core Idea

A Docker container is normally **isolated** — anything written inside it disappears when the container is deleted. A **volume mount** punches a hole through that isolation: it links a folder *inside* the container to a folder *outside* the container (on your actual machine), so the same data is visible and persists on both sides.

- **Host path** = the folder's location on your **machine** (the "host")
- **Container path** = the folder's location **inside the container's filesystem** (as the application inside it sees it)

They're two addresses pointing to **one shared folder**.

---

## In the Postgres Case

Postgres, running inside the container, doesn't know or care about Docker — it just writes its database files to a hardcoded path it expects:

```
/var/lib/postgresql/data
```

This is the **container path** — non-negotiable, baked into how the official Postgres image works.

The **host path** is *your choice* — any folder on your machine, e.g.:

```
/Users/prem/docker-volumes/paypulse-pg
```

You're telling Docker: *"whatever Postgres writes to `/var/lib/postgresql/data` inside the container, mirror it into this real folder on my machine."*

---

## Why This Matters

Without this mapping, deleting or recreating the container wipes all tables and data — the container's internal filesystem is destroyed along with it.

With the volume mount:
- The actual data files live safely on your machine's disk
- You can delete the container, spin up a fresh one, point it at the same host path, and your data is still there
- This decouples your **data's lifecycle** from your **container's lifecycle**

---

## Visual Reference

```
Your Machine                                  Container
─────────────────────────────────────        ─────────────────────────────
/Users/prem/docker-volumes/paypulse-pg  <──>  /var/lib/postgresql/data
        (host path)                                (container path)
```

Anything Postgres writes on the right instantly appears on the left, and survives even if the container on the right is destroyed.

---

## Practical Notes

- On Mac, Docker Desktop will auto-create the host path folder if it doesn't already exist when you configure the mount
- Verify your data is actually landing on disk by checking the host path folder in Finder/File Explorer after running some queries
- Named volumes (managed by Docker itself, visible under the **Volumes** tab) are an alternative to bind-mounting a specific host folder — functionally similar for persistence, but Docker manages the actual storage location rather than you specifying an exact path