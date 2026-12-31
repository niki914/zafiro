# Python, Shell, SSH y extensión con Skills en el dispositivo

> Zafiro trae integrados en el teléfono Android local un entorno de ejecución Python 3 en proceso independiente (Chaquopy), un Shell con tres identidades, un cliente SSH que mantiene la conexión activa frente a Doze, herramientas de lectura/escritura de archivos del espacio de trabajo, el encapsulado de herramientas personalizadas con Py-Meta-Tool y un sistema progresivo de Skills: sin depender de un sandbox remoto en la nube, en el dispositivo se puede completar la ejecución de scripts, la creación de herramientas propias y la operación de servidores remotos.

## Python 3 nativo y Py-Meta-Tool: el agente fabrica sus propias herramientas y las llama en el mismo turno

En muchos clientes de IA móviles, la «capacidad de código» necesita subir el script a un sandbox en la nube para ejecutarlo: no puede acceder a los archivos locales ni convertirse en una capacidad reutilizable a largo plazo. Zafiro ejecuta Python directamente en el teléfono local:

- **Python 3 en proceso independiente**: basado en Chaquopy, corre en un proceso Python independiente, aislado de la aplicación principal; sin Root y sin necesidad de configurar Termux aparte, en el teléfono puedes ejecutar scripts, procesar archivos locales o analizar datos;
- **5 herramientas Python Seed incluidas**: vienen preinstaladas `web_search` (búsqueda web), `web_read` (extracción del cuerpo de una página), `download_file` (descarga de archivos), `install_apk` (instalación de APK) y `launch_wechat` (lanzar WeChat), todas directamente visibles y modificables;
- **Mecanismo de autoextensión Py-Meta-Tool**: ante una tarea que hay que reutilizar repetidamente (por ejemplo, analizar facturas en un formato concreto, llamar a una API interna o procesar por lotes archivos locales), el agente puede encapsularla mediante `py_meta_tools` en una nueva herramienta Python personalizada. **Una vez escrita y activada la herramienta, en el mismo turno de conversación queda registrada al instante en el entorno de ejecución (`ToolRegistrySynchronizer`) y lista para llamarla directamente**;
- **Conexión con CodeMode y MCP**:
  - con el [CodeMode](https://github.com/niki914/zafiro/blob/main/docs/android/es/codemode-token-optimization.md) activado por defecto, todas las herramientas Python personalizadas se registran plegadas automáticamente y no aumentan el tamaño del esquema de la petición;
  - con el [servidor MCP](https://github.com/niki914/zafiro/blob/main/docs/android/es/two-way-mcp.md) activado, las herramientas Python personalizadas activadas se pueden exponer directamente a agentes de código en la computadora como Claude Code o Cursor para que las llamen.

## Shell, SSH y herramientas de archivos del espacio de trabajo

| Capacidad de la herramienta | Características principales | Requisitos de permisos |
|---|---|---|
| **Shell local** | Admite ejecutar comandos con tres identidades: **usuario normal (user)**, **Shizuku** y **Root**; combinado con las [reglas de aprobación de ejecución](https://github.com/niki914/zafiro/blob/main/docs/android/es/security-and-privacy.md) para interceptar o confirmar comandos peligrosos | La identidad normal no necesita permisos; Shizuku / Root necesitan la autorización correspondiente |
| **Conexión remota SSH** | Conecta tu máquina de desarrollo, un VPS o el Termux local del teléfono; optimizado para no perder la conexión durante el reposo de Android (**Doze / Idle**), para que los comandos largos no se desconecten con facilidad; al activar el mantenimiento de la conexión admite solicitar la exención de la optimización de batería | Red y las credenciales SSH que configures tú (sin Root) |
| **Lectura/escritura de archivos del espacio de trabajo** | Herramientas `write` / `edit` integradas, para gestionar scripts, configuración, registros y el árbol de código fuente Java de los Dynamic Hooks | El espacio de trabajo en el sandbox de la app no necesita permisos especiales |
| **Inyección de variables de entorno en ejecución** | Puedes mantener en los ajustes variables de entorno personalizadas e inyección de contexto, sin tener que repetir en cada conversación direcciones de servidor, rutas y demás información fija | Sin permisos especiales |

## Sistema de Skills: carga según necesidad, con instalación directa desde GitHub

Apilar en el System Prompt global las instrucciones largas de operación de todos los ámbitos desperdicia tokens y se interfiere mutuamente. Zafiro usa el mecanismo **Skills** de carga según necesidad (`load_skill`), admite vigilar dinámicamente los cambios de los archivos Skill locales y en el campo de entrada completar y llamar rápidamente con `/`.

**7 Skills Seed integradas**:

| Skill integrada | Flujo de trabajo del que se encarga |
|---|---|
| `phone-use` | Especificación de operación de pantalla con prioridad a la pantalla virtual (árbol semántico primero, captura de pantalla como respaldo, prevención de toques erróneos y verificación de estado) |
| `browser-use` | Controlar Chrome en la pantalla virtual horizontal para lectura web interactiva y operación de formularios |
| `app-patch` | Flujo cerrado de Dynamic Hooks (crear el paquete → escribir Java 8 → compilar el DEX con ECJ → verificar con un arranque en frío en la pantalla virtual) |
| `termux` | Colaborar en la operación del entorno de terminal de Termux |
| `skill-creator` | Ayudar a escribir nuevas Skills personalizadas conformes a la especificación |
| `install-skill-from-github` | Descargar e instalar directamente Skills de la comunidad desde repos GitHub |
| `zafiro-config` | Ayudar a ver y ajustar la propia configuración de Zafiro |

---

### Documentación relacionada

- [CodeMode y gestión del contexto](https://github.com/niki914/zafiro/blob/main/docs/android/es/codemode-token-optimization.md) — cómo las herramientas personalizadas se combinan y ejecutan encadenadas en el sandbox QuickJS
- [MCP bidireccional](https://github.com/niki914/zafiro/blob/main/docs/android/es/two-way-mcp.md) — exponer al agente de código de la computadora las herramientas Python personalizadas del teléfono
- [Seguridad y privacidad](https://github.com/niki914/zafiro/blob/main/docs/android/es/security-and-privacy.md) — las tres identidades del Shell y las reglas de interceptación de comandos peligrosos
- [Copia de seguridad local y migración a otro teléfono](https://github.com/niki914/zafiro/blob/main/docs/android/es/backup-and-restore.md) — cómo se empaquetan y migran las herramientas Python personalizadas y las Skills
