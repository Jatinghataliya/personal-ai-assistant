# Personal AI Assistant — Phase 0: Engineering Foundation

**Document version:** 1.0  
**Created:** 31 December 2026  
**Project baseline:** Java 21, Maven multi-module, Spring Boot  
**Status:** Execution checklist

---

## 1. Phase objective

Establish a reproducible, version-controlled development foundation for the Personal AI Assistant before implementing business features.

At the end of Phase 0:
- The repository has a clear Maven multi-module structure.
- Java 21 is the project compilation target.
- The five initial backend modules build together and individually.
- Maven Wrapper is committed, so contributors do not depend on a globally installed Maven version.
- Every service has a minimal Spring Boot application and a health endpoint.
- Local configuration and secrets are handled safely.
- GitHub Actions verifies the build on every push and pull request.

**Important:** Phase 0 creates the engineering foundation only. It does not implement login, chat, AI orchestration, email, memory or document features.

## 2. Agreed technology and project decisions

| Item | Decision |
|---|---|
| Operating system for initial development | Windows 11 |
| Java | Java 21 |
| Existing local Java installation | Java 25; keep it installed |
| Build system | Maven multi-module |
| Backend framework | Spring Boot |
| AI integration | Spring AI, introduced when LLM Gateway is implemented |
| Source control | Git and GitHub |
| Local infrastructure | Docker Compose, introduced progressively |
| Database migrations | Flyway, introduced with the first database-backed feature |
| Initial modules | API Gateway, Identity, Communication, AI Orchestration, LLM Gateway |
| Group ID | `com.personalassistant` |
| Root artifact ID | `personal-ai-assistant` |
| Project version | `0.1.0-SNAPSHOT` |
| Frontend | React.js + TypeScript, separate from Maven reactor |

### Java version policy

Java 25 is already installed locally. Keep it; do not uninstall it. Install a Java 21 JDK alongside it and configure this project to use Java 21.

The project should explicitly compile with Java 21 using Maven compiler `release=21`. Check the effective runtime using `java -version` and `mvn -version`, because Maven uses the JDK selected by `JAVA_HOME`/`PATH`.

Do not change the project's Java target to 25 merely because Java 25 is installed. A future upgrade can be evaluated as a deliberate compatibility change.

## 3. Repository structure

Create one Git repository with the following initial structure:

```text
personal-ai-assistant/
├── pom.xml
├── .gitignore
├── README.md
├── .editorconfig
├── .gitattributes
├── mvnw
├── mvnw.cmd
├── .mvn/
│   └── wrapper/
│       ├── maven-wrapper.properties
│       └── ... wrapper support files
│
├── backend/
│   ├── pom.xml
│   ├── api-gateway/
│   │   ├── pom.xml
│   │   └── src/
│   ├── identity-service/
│   │   ├── pom.xml
│   │   └── src/
│   ├── communication-service/
│   │   ├── pom.xml
│   │   └── src/
│   ├── ai-orchestration-service/
│   │   ├── pom.xml
│   │   └── src/
│   └── llm-gateway/
│       ├── pom.xml
│       └── src/
│
├── frontend/
│   └── web-app/                 # created in the frontend phase
│
├── infrastructure/
│   └── docker/                  # Compose files added as needed
│
├── contracts/
│   ├── openapi/
│   ├── asyncapi/
│   └── json-schema/
│
└── docs/
    ├── architecture/
    └── development/
```

The root POM coordinates the Maven reactor. The backend POM manages backend dependencies and plugins. Each service is a Maven module and should remain independently buildable.

Do not create empty placeholder services for all future domains now. Add Memory, Document, Career, Governance and Notification modules when their implementation phases begin.

## 4. Initial service responsibilities

| Module | Phase 0 responsibility | Later responsibility |
|---|---|---|
| `api-gateway` | Minimal Spring Boot application and health endpoint | Route external requests and provide BFF composition |
| `identity-service` | Minimal Spring Boot application and health endpoint | Users, credentials, sessions and linked identities |
| `communication-service` | Minimal Spring Boot application and health endpoint | Conversations, messages, email threads and drafts |
| `ai-orchestration-service` | Minimal Spring Boot application and health endpoint | Supervisor, plans, agent registry and workflow metadata |
| `llm-gateway` | Minimal Spring Boot application and health endpoint | Provider adapters, model routing, usage and budgets |

Use service-specific package roots:

```text
com.personalassistant.gateway
com.personalassistant.identity
com.personalassistant.communication
com.personalassistant.orchestration
com.personalassistant.llmgateway
```

## 5. Maven design requirements

### Root POM

The root `pom.xml` should:
- Use `packaging=pom`.
- Define project coordinates and common properties.
- Include `backend` as a Maven module.
- Avoid containing application dependencies.

### Backend parent POM

The `backend/pom.xml` should:
- Use `packaging=pom`.
- Inherit from the root POM.
- List the five initial service modules.
- Import the selected Spring Boot BOM or inherit from the selected Spring Boot parent (choose one consistent approach).
- Centralize dependency and plugin versions.
- Configure Java compiler release 21.
- Configure test and packaging plugin defaults.

### Service POMs

Each service POM should:
- Inherit from the backend parent.
- Have its own artifact ID.
- Declare only dependencies that service uses.
- Include Spring Boot application packaging where appropriate.
- Be independently buildable through Maven's reactor.

Do not add every Spring starter to every service. For the initial skeleton, use only the minimum dependencies needed for a Boot application and health/Actuator endpoint.

### Version selection

Before writing the POMs, select a compatible Spring Boot and Spring AI release combination. Verify the official compatibility guidance and use a stable release, not a snapshot. Record selected versions in the root/backend POM properties or dependency management. Avoid duplicating version numbers in individual service POMs.

## 6. Windows development environment setup

### 6.1 Install and select Java 21

1. Keep the existing Java 25 installation.
2. Install a Java 21 JDK distribution from a trusted vendor.
3. Locate the Java 21 installation directory, for example:
   `C:\Program Files\Java\jdk-21`
4. Configure `JAVA_HOME` to the Java 21 directory for this project environment.
5. Ensure `%JAVA_HOME%\bin` is ahead of Java 25 in the effective `PATH`.
6. Open a new PowerShell window.

Verify:

```powershell
java -version
javac -version
$env:JAVA_HOME
where.exe java
```

Expected: Java and compiler report version 21, and `JAVA_HOME` points to the Java 21 JDK.

If you need Java 25 for another project, use a separate terminal environment or update `JAVA_HOME` and `PATH` when switching projects. Do not change system-wide settings unnecessarily.

### 6.2 Check supporting tools

Run:

```powershell
git --version
mvn -version
docker --version
docker compose version
```

Maven's output should show that it is running with Java 21. A global Maven installation is useful for bootstrapping the Maven Wrapper, but day-to-day builds should use `mvnw.cmd`.

Docker Desktop is not required to compile the initial skeleton. It will be needed when we introduce local infrastructure such as PostgreSQL.

### 6.3 Initialize Git

From the repository root:

```powershell
git init
git branch -M main
```

Create `.gitignore` entries for at least:
- `target/`
- `.idea/`
- `.vscode/` where local-only
- `*.iml`
- `.env`
- `.env.*` except explicitly safe example files
- logs and temporary files
- OS-generated files

Never commit API keys, OAuth client secrets, database passwords, private keys or real `.env` files. Provide `.env.example` with placeholder values only when configuration is introduced.

## 7. Phase 0 execution plan

### Task 0.1 — Verify workstation

- [ ] Install Java 21 JDK alongside Java 25.
- [ ] Set project terminal to use Java 21.
- [ ] Verify `java`, `javac` and Maven runtime versions.
- [ ] Verify Git.
- [ ] Verify Docker Desktop and Compose availability (needed later, not a blocker for initial compile).

**Evidence:** captured command output showing Java 21 and tool versions.

### Task 0.2 — Create repository and standards

- [ ] Create GitHub repository.
- [ ] Create the directory structure.
- [ ] Add `.gitignore`, `.editorconfig`, `.gitattributes` and README.
- [ ] Initialize `main` branch.
- [ ] Define branch and commit conventions.
- [ ] Add a short local development setup section to README.

**Evidence:** clean initial repository with no secrets or generated build files committed.

### Task 0.3 — Create Maven reactor

- [ ] Create root `pom.xml`.
- [ ] Create `backend/pom.xml`.
- [ ] Add the five service modules.
- [ ] Add Maven Wrapper.
- [ ] Configure Java compiler release 21.
- [ ] Centralize compatible Spring Boot and plugin versions.
- [ ] Verify parent/module relationships and relative paths.

**Evidence:** Maven lists and builds all expected modules.

### Task 0.4 — Add minimal Spring Boot applications

For each of the five services:
- [ ] Add a main application class.
- [ ] Add minimal application configuration.
- [ ] Add Actuator health endpoint.
- [ ] Use a unique local server port.
- [ ] Do not add business logic or unnecessary dependencies.

Suggested development ports (subject to later confirmation):

| Service | Port |
|---|---:|
| API Gateway | 8080 |
| Identity Service | 8081 |
| Communication Service | 8082 |
| AI Orchestration Service | 8083 |
| LLM Gateway | 8084 |

Use `/actuator/health` for the initial local health check. Keep actuator exposure restricted to the intended health endpoint; do not expose environment, beans, config or other sensitive actuator endpoints publicly.

**Evidence:** each service starts and returns a healthy status locally.

### Task 0.5 — Verify build and module independence

From repository root:

```powershell
.\mvnw.cmd clean verify
```

Build a single module with its required reactor dependencies:

```powershell
.\mvnw.cmd -pl backend/identity-service -am clean verify
```

Run tests:

```powershell
.\mvnw.cmd test
```

Inspect the reactor:

```powershell
.\mvnw.cmd -pl backend help:effective-pom
```

**Evidence:** all builds complete successfully and each service can be built through the reactor.

### Task 0.6 — Add CI

Create a GitHub Actions workflow that:
- Checks out the repository.
- Sets up the chosen Java 21 distribution.
- Uses Maven Wrapper.
- Caches Maven dependencies.
- Runs `./mvnw clean verify` on pushes and pull requests.
- Fails the workflow if compilation or tests fail.

Do not add deployment credentials or production deployment steps in Phase 0.

**Evidence:** GitHub Actions reports a successful build for the initial commit and a test pull request.

## 8. Definition of done

Phase 0 is complete only when all of these are true:

- [ ] Java 21 is selected for the project; Java 25 remains installed if needed.
- [ ] Repository structure matches the agreed layout.
- [ ] Root and backend parent POMs are present.
- [ ] Five initial service modules are present.
- [ ] Maven Wrapper is committed and usable on Windows.
- [ ] All five services contain minimal Spring Boot applications.
- [ ] Health endpoint works for each service.
- [ ] `.\mvnw.cmd clean verify` succeeds from the repository root.
- [ ] A single module can be built with `-pl ... -am`.
- [ ] No secrets or local-only configuration are committed.
- [ ] GitHub Actions runs the build successfully.

## 9. Out of scope for Phase 0

Do not implement these yet:
- User registration, login or OAuth flows.
- Conversation and message business APIs.
- OpenAI or Ollama model calls.
- Supervisor planning or agent execution.
- PostgreSQL business schemas or production database migrations.
- RabbitMQ messaging or Temporal workflows.
- Email, document or career functionality.
- AWS deployment, Kubernetes or production infrastructure.

These belong to later increments. Keeping Phase 0 narrow makes the foundation easier to verify.

## 10. Risks and safeguards

| Risk | Safeguard |
|---|---|
| Maven runs on Java 25 unintentionally | Verify `mvn -version`; set `JAVA_HOME` to JDK 21 |
| Incompatible Spring Boot/Spring AI versions | Confirm official compatibility before pinning versions |
| Parent/module path errors | Verify module declarations and run Maven reactor build early |
| Overloaded service dependencies | Add only dependencies required by each service |
| Secrets committed accidentally | Use environment variables and `.gitignore`; review `git status` before commits |
| Health endpoints expose sensitive details | Expose only health endpoint and restrict management access |
| Phase 0 expands into feature development | Enforce the explicit out-of-scope list |

## 11. First working session checklist

Start with workstation verification. Run these commands in PowerShell and save the output:

```powershell
java -version
javac -version
$env:JAVA_HOME
where.exe java
mvn -version
git --version
docker --version
docker compose version
```

Review the output before changing environment variables or generating project files. If Java 25 is the only installed JDK, install Java 21 alongside it and verify the new terminal is using Java 21.

**Next milestone after Phase 0:** Phase 1, Increment 2 — implement the first chat slice, beginning with PostgreSQL, Flyway, Identity and Communication APIs, then connect the LLM Gateway and React chat interface.
