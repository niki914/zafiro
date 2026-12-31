# Dynamic Hooks: dejar que un agente de IA escriba, compile y depure módulos Xposed / LSPosed directamente en el teléfono

> Los Dynamic Hooks de Zafiro permiten que el agente de IA escriba código Hook en Java 8 de varios archivos directamente en el teléfono Android, lo compile a DEX con el compilador ECJ del propio dispositivo, lo implante en la aplicación destino y lo pruebe por sí mismo arrancándola en frío en una pantalla virtual. Es compatible con cargadores de módulos como LSPosed, LSPatch y NPatch, y en todo el proceso no necesitas ni una computadora, ni empaquetar e instalar un APK a mano, ni reiniciar el teléfono.

## Cómo se siente usarlo

El flujo tradicional para escribir un módulo Xposed / LSPosed es pesado: abrir Android Studio en la computadora, configurar Gradle, buscar la clase destino, escribir el Hook, compilar el APK, pasarlo al teléfono e instalarlo, marcar el alcance en LSPosed, forzar la parada de la app destino, abrirla a mano para reproducir el problema, revisar logcat para depurar, y volver a la computadora a cambiar el código y repetir.

En Zafiro, todo el proceso se concentra en un único ciclo dentro de una conversación:

1. Le dices a Zafiro lo que necesitas, por ejemplo: «bloquea el anuncio de apertura de esta app», «intercepta este diálogo emergente» o «haz un Hook de este método y registra los parámetros de cada llamada».
2. El agente crea el paquete de parche y escribe el código fuente Java; compila a DEX directamente en el teléfono (si hay errores de sintaxis o de firma, el diagnóstico del compilador vuelve al agente, que lo corrige hasta que pasa).
3. Una vez implantado el resultado, el agente fuerza la parada de la app destino, la levanta en una **pantalla virtual en segundo plano**, opera la interfaz por sí mismo recorriendo la ruta que dispara el Hook y, al mismo tiempo, lee el registro estructurado de eventos de ejecución para confirmar que el Hook se ha activado.
4. Tú miras la ventana flotante de la pantalla virtual y basta: **sin tocar la computadora, sin instalar un APK nuevo a mano, sin reiniciar el teléfono y sin tener que probarlo tú una y otra vez**. Cuando el agente comprueba que `BOOT` y `HOOK_OK` pasan por completo y no hay errores de ejecución, el parche queda activado.

## Para qué sirve concretamente

- **Eliminar anuncios de apertura y diálogos que molestan**: interceptar la inicialización conocida de un SDK publicitario, saltar la cuenta atrás de la pantalla de apertura, interceptar diálogos promocionales concretos o avisos de actualización.
- **Personalizar el comportamiento de una app**: modificar el valor devuelto por un método de activación, eliminar entradas de interfaz que no necesitas, ajustar con precisión el comportamiento de interacción de las apps que usas a diario.
- **Ingeniería inversa y depuración en ejecución**: hacer Hook de un método o constructor destino y, en el callback, imprimir los parámetros de entrada y el valor devuelto, o usar `api.getPath(...)` para leer campos de objetos profundos, junto con `api.emit(...)` para emitir eventos JSON estructurados y localizar el problema.
- **Gestión ligera y centralizada**: sin tener que instalar un APK Xposed independiente por cada pequeño ajuste, todos los paquetes de parche viven en la página de gestión de Hooks de Zafiro para activarlos, desactivarlos, editarlos o borrarlos cuando quieras.

## Cómo funciona por debajo «sin computadora, sin empaquetado, con autoverificación»

Toda la cadena se completa en el teléfono local, en cinco pasos:

1. **Un contrato Java 8 controlado para Dynamic Hooks (`minSdk 26`)**
   El agente no introduce directamente `de.robv.android.xposed.*`, sino que escribe código fuente Java 8 de varios archivos orientado a `com.niki914.xposed.api.dynamic.*` (el que ofrece Zafiro), implementando un `DynamicHook` con un constructor público sin parámetros. La interfaz cubre el Hook de métodos y constructores (`hookBefore`, `hookAfter`, `hookMethod`, `hookAllMethods`, `hookConstructor`, `hookAllConstructors`, `hookMember`), la llamada por reflexión y la lectura/escritura de campos (`callMethod`, `getField`, `setField`, `getPath`), la vinculación a un ClassLoader concreto (`withClassLoader`) y la salida de registros y eventos (`log`, `emit`, `dump`).
2. **Compilador DEX en el dispositivo (`libs/dex-compiler`)**
   El código fuente se compila en el teléfono local con ECJ y se empaqueta como DEX, sin depender de ningún servidor de compilación en la nube. En tiempo de compilación, las importaciones están limitadas a los paquetes habituales de Java y del framework de Android y a la lista de permitidos de `com.niki914.xposed.api.dynamic.*`.
3. **Implantación dinámica y reintento tras carga diferida**
   El paquete DEX compilado se implanta en local por nombre de paquete y, cuando la app destino arranca en frío y tras `Application.attachBaseContext`, se llama sincrónicamente a `onLoad(DynamicHookApi)` para completar el registro. Si la clase destino está en un DEX cargado más tarde de forma dinámica, el Hook basado en el nombre de la clase como cadena de texto se reintenta automáticamente cuando aparece un nuevo `BaseDexClassLoader` (primero genera un `HOOK_ERR` con `deferred=true` y, cuando acierta, emite después un `HOOK_OK` con `deferred-hooked`).
4. **Autoprueba en pantalla virtual y verificación de eventos estructurados**
   El agente ejecuta `am force-stop <packageName>` con Shizuku o Root para arrancar en frío la app destino, la levanta en la pantalla virtual y dispara la página correspondiente; después lee `dynamic_hooks/events/<packageName>.jsonl` y, por el `pid` más reciente, comprueba `BOOT`, todos los `HOOK_OK` esperados, cero `RUNTIME_ERR` y los registros `LOG` / `EMIT` posteriores a la activación. Si la ruta de clases o la firma de parámetros está mal escrita, `HOOK_ERR` devuelve las firmas candidatas del método o la cadena de ClassLoader, para que el agente corrija a partir de información real de ejecución en vez de adivinar a ciegas.
5. **Disyuntor de excepciones y migración con copias de seguridad**
   El entorno de ejecución del host trae integrado un disyuntor para los callbacks (pasa automáticamente a `tripped` para proteger al host cuando estalla una ráfaga de excepciones); los paquetes de parche también se pueden exportar y migrar completos con el grupo **Hooks** de la [copia de seguridad `.zafiro`](https://github.com/niki914/zafiro/blob/main/docs/android/es/backup-and-restore.md).

## Ejemplo mínimo de código fuente

```java
package com.example.patch;

import com.niki914.xposed.api.dynamic.DynamicHook;
import com.niki914.xposed.api.dynamic.DynamicHookApi;

public class MainHook implements DynamicHook {
    @Override
    public void onLoad(DynamicHookApi api) {
        api.hookBefore(
            "com.example.app.FeatureGate",
            "isEnabled",
            new Object[] { "java.lang.String", "int" },
            ctx -> {
                String key = (String) ctx.args()[0];
                if ("splash_ad".equals(key)) {
                    ctx.setResult(Boolean.FALSE);
                    api.emit("ad_blocked", "{\"key\":\"" + key + "\"}");
                }
            }
        );
    }
}
```

## Requisitos previos y límites

| Elemento | Situación real |
|---|---|
| **Cargador de módulos y permisos** | Implantar un paquete requiere **Root**; la app destino debe estar dentro del alcance de **LSPosed** (o de cargadores compatibles como **LSPatch** y **NPatch**); arrancar en frío la app destino requiere Shizuku o Root |
| **¿Incluye herramientas de descompilación?** | **No las incluye**. Cuando solo se trata de APIs estándar del framework de Android (como Toast, Dialog o el ciclo de vida de Activity), el agente puede escribir el código directamente; cuando se trata de nombres de clases ofuscados o métodos de negocio de la app destino, el agente **no se inventa los nombres de clase**: necesitas aportarlos tú, o conectar un servicio de descompilación mediante [MCP](https://github.com/niki914/zafiro/blob/main/docs/android/es/two-way-mcp.md) (como [REA](https://github.com/morluto/rea) o el «APK MCP» integrado en MT Manager) |
| **¿Necesita reiniciar el teléfono?** | **No requiere reiniciar el teléfono**; pero el DEX recién compilado necesita un **arranque en frío** de la app destino (forzar parada y reabrir) para cargarse |
| **Protección de procesos del sistema** | Los procesos del sistema con `uid < 10000` **nunca cargan** Dynamic Hooks, para evitar que un error afecte al framework del sistema y provoque excepciones o bucles de reinicio |
| **Confirmación en la primera creación** | Antes de crear por primera vez un paquete App Patch se pedirá el consentimiento explícito del usuario, una sola vez |
| **Verificación en páginas con cuenta y datos privados** | En rutas de activación que necesitan tu sesión iniciada o una operación manual compleja, el agente te dejará operar tú mismo en la interfaz y después volverá a leer los eventos de ejecución para comprobar el resultado |

---

### Documentación relacionada

- [Phone-Use y pantalla virtual en segundo plano](https://github.com/niki914/zafiro/blob/main/docs/android/es/virtual-display-phone-use.md) — cómo el agente abre y prueba automáticamente la app destino en una pantalla virtual
- [MCP bidireccional](https://github.com/niki914/zafiro/blob/main/docs/android/es/two-way-mcp.md) — conecta REA o el APK MCP de MT Manager para completar la cadena «análisis de descompilación → escribir Hook → verificar en pantalla virtual»
- [Copia de seguridad local y migración a otro teléfono](https://github.com/niki914/zafiro/blob/main/docs/android/es/backup-and-restore.md) — cómo migrar los paquetes de Hooks con la copia de seguridad `.zafiro`
- [Por qué Zafiro](https://github.com/niki914/zafiro/blob/main/docs/android/es/why-zafiro.md) — la escalera de permisos completa y el panorama de capacidades
