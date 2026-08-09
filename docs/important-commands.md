# runs the Maven Wrapper's dependency:resolve goal, which resolves all project dependencies (main, test, plugin) and downloads them into your local .m2 repository — without actually compiling or building the project.

./mvnw dependency:resolve



# This command opens an interactive PostgreSQL terminal inside a running Docker container named paypulse-db to let you manage your database directly.Command Breakdowndocker exec: Tells Docker to run a new command inside an existing, active container.-it: Combines -i (interactive) and -t (tty). This keeps the session open and lets you type commands and see responses in real time.paypulse-db: The specific name of the Docker container you are entering.psql: The PostgreSQL command-line tool used to run SQL queries.-U paypulse: Specifies the database username (paypulse) to log in with.-d postgres: Specifies the name of the database (postgres) you want to connect

docker exec -it paypulse-db  psql -U paypulse  -d postgres


