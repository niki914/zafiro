# Phone-Use y pantalla virtual en segundo plano: operar el teléfono automáticamente en segundo plano, con código abierto y sin Root

> El Phone-Use de Zafiro usa un mecanismo de interacción en dos capas —«árbol semántico de accesibilidad primero, captura de pantalla visual como respaldo»— y por defecto ejecuta las tareas preferentemente en una pantalla virtual en segundo plano mediante Shizuku / Sui. Ofrece una experiencia parecida a la de Doubao Phone —que un agente opere el teléfono en segundo plano—, pero sin estar atado a un hardware concreto ni a un modelo en la nube cerrado: cualquier teléfono Android 8.0+ con Shizuku o Sui configurado (sin Root) permite que la IA opere apps en segundo plano, y tu pantalla principal se usa con normalidad sin interrupciones.

## Por qué la «pantalla virtual en segundo plano» es mucho más práctica que apropiarse de la pantalla principal

Muchas soluciones de automatización del teléfono se apropian directamente de tu pantalla principal física: en cuanto una tarea arranca, solo puedes quedarte mirando cómo el teléfono toca la pantalla por su cuenta, de un lado a otro; no puedes responder a WeChat, no puedes cambiar de app, y si tocas algo por error todo el flujo se desordena.

La estrategia por defecto de Zafiro es **Virtual First (pantalla virtual primero)**:

- Una vez configurado **Shizuku o Sui** en el dispositivo (ninguno necesita Root), el agente crea para la conversación actual una pantalla virtual independiente en segundo plano y arranca directamente la app destino en la pantalla virtual;
- Tu pantalla principal física queda completamente libre: puedes seguir viendo videos, responder mensajes o desplazarte por tu feed;
- En la pantalla verás una ligera **tarjeta flotante mini de la pantalla virtual**, para seguir el progreso del segundo plano con solo echar un ojo; al tocar la tarjeta, esta se despliega con suavidad hasta convertirse en una ventana completa y admite **inyección directa de toques**: si el flujo llega a introducir una contraseña, un código de verificación o una confirmación de pago, tocas tú mismo en la ventana desplegada y la tarea continúa;
- Admite **modo horizontal** (por ejemplo, al abrir Chrome para consultar una web o rellenar un formulario, la pantalla virtual arranca en horizontal: campo de visión más amplio y menos giros de página repetidos);
- Cuando en la conversación actual ejecutas **Fork, Regenerar (Regenerate) o Retroceder (Rewind)**, la pantalla virtual asociada se transfiere sin interrupciones junto con la sesión, sin tener que reabrir la app y rehacer el flujo desde cero.

Si no hay Shizuku / Sui configurado, o la creación de la pantalla virtual falla, Zafiro pasa automáticamente al **modo pantalla principal** (solo necesita activar el servicio de accesibilidad de Android).

## Escenarios típicos de uso

- **Encargar en segundo plano operaciones cotidianas en apps**: dejar que la IA abra en la pantalla virtual en segundo plano apps de comida a domicilio, música, compras, reservas de billetes o de información, y complete pasos engorrosos como buscar, comparar precios, elegir canciones o preparar un pedido, mientras tú te quedas en la pantalla principal haciendo otra cosa.
- **Navegación web interactiva (Skill `browser-use` integrada)**: para tareas web que necesitan toques, rellenar formularios o estado de sesión iniciado, el agente arranca Chrome en la pantalla virtual horizontal; Chrome en Android expone el DOM de la web en el árbol de vistas, lo que permite al agente leer la página, tocar enlaces y rellenar formularios como si operara una app nativa.
- **Verificar parches automáticamente junto con los [Dynamic Hooks](https://github.com/niki914/zafiro/blob/main/docs/android/es/ai-xposed-dynamic-hooks.md)**: justo al terminar de escribir un parche Xposed, el agente arranca en frío la app destino en la pantalla virtual, recorre la ruta de reproducción y comprueba los registros Hook de ejecución, sin interrumpir en ningún momento tu pantalla en primer plano.

## Mecanismo de interacción subyacente: primero el árbol semántico, coordenadas visuales como respaldo

Zafiro no tira en cada paso una captura de pantalla completa en alta resolución al modelo multimodal para que adivine coordenadas a ciegas, sino que coordina por capas:

| Capa de interacción | Objeto aplicable | Implementación y beneficio |
|---|---|---|
| **Capa de árbol semántico (prioritaria)** | Apps nativas de Android, ajustes del sistema, páginas web de Chrome | Mediante el módulo de accesibilidad se extraen los nodos con dos niveles de profundidad y se reutilizan los recursos (pooling); se toca, se escribe, se desplaza o se buscan nodos por palabra clave según el `token` del nodo; tras cada operación de escritura se espera automáticamente a que la interfaz se estabilice (settle) y se devuelve el nuevo árbol de nodos actualizado, evitando el gasto redundante de leer la pantalla y de procesar capturas |
| **Capa de píxeles visuales (según necesidad)** | Interfaces dibujadas por código como Canvas / Flutter / Unity, o cuando el árbol de vistas está vacío | Se captura la pantalla y, según el tamaño real de la pantalla y la proporción de escala de la captura, se convierten las coordenadas a píxeles físicos antes de tocar o deslizar |

Algunos detalles de ingeniería que afectan directamente a la tasa de éxito:

- **Evitar la zona de intercepción de gestos en los bordes del sistema**: el desplazamiento y el deslizamiento arrancan por defecto desde el centro del contenedor, evitando la barra de gestos inferior, la barra de navegación y la barra flotante de reproducción;
- **Reconocer el fondo de una lista**: cuando tras dos deslizamientos seguidos el árbol de nodos visible no cambia y no hay indicador de carga, se deja de deslizar a ciegas, para evitar bucles infinitos;
- **Memoria de trampas de la interfaz**: al encontrarse con una estructura anómala estable de una app (como un contenedor padre tocable engañoso, una máscara transparente o una zona de toque desviada), el agente anota con Memory el patrón de esa aplicación y la próxima vez lo evita directamente al operar.

## Requisitos de permisos y límites reales

| Modo de ejecución | Permisos necesarios | ¿Se puede usar en paralelo con la pantalla principal? |
|---|---|---|
| **Modo pantalla virtual en segundo plano (recomendado)** | Servicio de accesibilidad + Shizuku o Sui (sin Root) | **Sí**, la pantalla principal se usa con normalidad sin interferencias |
| **Modo pantalla principal física (retroceso)** | Solo el servicio de accesibilidad | No, el agente opera directamente la pantalla visible actual |

- **Autorización y detención ante fallos**: en el primer uso de Phone-Use se pedirá tu consentimiento explícito; si falta un permiso o el sistema lo deniega, se explicará directamente y se detendrá, sin reintentarlo sin límite.
- **Límite de protección de pantalla a nivel de sistema**: algunas apps bancarias, de pago o con protección contra capturas y grabaciones de pantalla (`FLAG_SECURE`), así como las que restringen estrictamente la visualización en pantalla secundaria, pueden presentar pantalla negra o negarse a responder en la pantalla virtual; en esos casos hay que volver a la pantalla principal o intervenir manualmente en los pasos sensibles desde la ventana desplegada.

---

### Documentación relacionada

- [Dynamic Hooks: escribir, compilar y depurar módulos Xposed directamente en el teléfono](https://github.com/niki914/zafiro/blob/main/docs/android/es/ai-xposed-dynamic-hooks.md)
- [CodeMode y gestión del contexto](https://github.com/niki914/zafiro/blob/main/docs/android/es/codemode-token-optimization.md) — cómo las tareas de automatización de varios pasos controlan el contexto y el gasto de tokens
- [Interacción diaria y memoria](https://github.com/niki914/zafiro/blob/main/docs/android/es/daily-workflow.md) — cómo Memory y las ramas de conversación transfieren la pantalla virtual
- [Por qué Zafiro](https://github.com/niki914/zafiro/blob/main/docs/android/es/why-zafiro.md) — la escalera de permisos completa y el panorama de capacidades
