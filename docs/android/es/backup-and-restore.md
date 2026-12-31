# Copia de seguridad local y migración a otro teléfono: un único archivo `.zafiro`

> Zafiro no depende de la sincronización con ninguna cuenta en la nube. Toda la configuración, las conversaciones, la memoria, las herramientas personalizadas, las Skills, las reglas de seguridad y los Dynamic Hooks se pueden empaquetar y exportar según necesidad en un único archivo local `.zafiro`, para hacer copias de seguridad o migrarlos a un nuevo dispositivo; la clave de API del modelo, las cabeceras personalizadas de petición y las credenciales MCP se excluyen automáticamente por defecto, para evitar que el archivo de la copia de seguridad filtre secretos.

## Los 8 grupos de copia de seguridad libremente marcables

La exportación y la importación se hacen con granularidad de grupo (correspondiente al `BackupGroup` del código fuente): puedes migrar todo el paquete, o exportar solo herramientas y reglas para compartirlas con otros dispositivos:

| Grupo de copia | Datos concretos que incluye |
|---|---|
| **Tools (herramientas)** | Interruptores de herramientas integradas, configuración de servidores MCP externos, ajustes del servidor MCP local, herramientas Python personalizadas, acciones globales rápidas de texto (Text Actions), prompts rápidos (Quick Prompts) |
| **Skills** | Skills personalizadas ya instaladas |
| **Conversations (conversaciones)** | Historial local de conversaciones y memoria persistente (Memory) |
| **Config (configuración)** | Configuración del catálogo de modelos, preferencias de la app y personalizaciones del tema de la interfaz |
| **Execution rules (reglas de ejecución)** | Reglas de seguridad y aprobación de comandos Shell |
| **Takeover rules (reglas de reemplazo)** | Estrategia de reemplazo del asistente de voz XiaoBu / XiaoAi |
| **Masking rules (reglas de enmascaramiento)** | Reglas de enmascaramiento de datos sensibles |
| **Hooks (Dynamic Hooks)** | Paquetes de Dynamic Hooks ya creados y su código fuente |

## Mecanismo de eliminación de secretos por defecto

Para evitar que al guardar un archivo `.zafiro` en una nube, enviártelo a ti mismo o compartir un paquete de reglas se filtren credenciales sin darte cuenta:

- **Modo por defecto (`Stripped`)**: excluye automáticamente la clave de API del modelo, las cabeceras personalizadas de petición al LLM, las cabeceras de autenticación de MCP externos y el Bearer Token del servidor MCP local, y el resto de la estructura de configuración se conserva tal cual;
- **Migración con secretos (`Included`)**: solo cuando en un escenario personal de cambio de teléfono marcas activamente «incluir secretos» las credenciales se escriben en el paquete de la copia de seguridad. Un archivo `.zafiro` exportado con esta opción marcada equivale a tener las credenciales en texto plano: guárdalo en un lugar seguro y no lo compartas públicamente.

## Comprobación al exportar y experiencia de importación

- **Plan de inspección previo a la exportación**: antes de escribir de verdad el archivo, se genera primero un plan de inspección (Inspection Plan) que muestra explícitamente qué grupos y elementos se empaquetarán en esta ocasión;
- **Progreso visual de importación**: al importar un archivo `.zafiro` se muestra una vista de progreso de comprobación y escritura;
- **Completamente local, sin permisos especiales**: la copia de seguridad y la restauración son por completo lectura/escritura de archivos locales, y no necesitan Root, Shizuku ni conexión de red.

---

### Documentación relacionada

- [Seguridad y privacidad](https://github.com/niki914/zafiro/blob/main/docs/android/es/security-and-privacy.md) — el enmascaramiento local de datos sensibles antes de enviar al modelo y las reglas de seguridad Shell
- [Interacción diaria y memoria](https://github.com/niki914/zafiro/blob/main/docs/android/es/daily-workflow.md) — las acciones rápidas, los prompts, la memoria y las conversaciones que migran con la copia
- [Dynamic Hooks: escribir, compilar y depurar módulos Xposed directamente en el teléfono](https://github.com/niki914/zafiro/blob/main/docs/android/es/ai-xposed-dynamic-hooks.md) — la exportación y restauración de los paquetes Hooks
- [Preguntas frecuentes (FAQ)](https://github.com/niki914/zafiro/blob/main/docs/android/es/faq.md)
