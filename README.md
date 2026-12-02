# Sustitulos2

Aplicación Android para convertir un TV Box en intermediario USB entre teclado/mouse y un teléfono Android.

## Objetivo

- El teclado y el mouse se conectan al TV Box.
- El teléfono Android se conecta al TV Box por USB.
- El TV Box actúa como cliente ADB autorizado.
- Se adapta el protocolo y el servidor de scrcpy para enviar entradas al teléfono.

## Estado actual: 0.1.0

Esta primera base crea el proyecto Android y una pantalla de diagnóstico que enumera dispositivos USB visibles para Android USB Host.

**Todavía no implementa ADB, scrcpy ni el envío de eventos al teléfono.** La detección USB es el primer chequeo técnico necesario para construir el transporte.

## Próximos hitos

1. Verificar detección del teléfono conectado por USB y solicitar permiso USB.
2. Implementar el transporte ADB host y el emparejamiento/autorización del teléfono.
3. Integrar el servidor compatible de scrcpy y el protocolo de control.
4. Capturar eventos de teclado y mouse del TV Box y enviarlos al teléfono.
5. Añadir visualización de pantalla opcional.

## Licencias

scrcpy está publicado bajo Apache-2.0. Cualquier código reutilizado debe conservar sus avisos de copyright y licencia, y las dependencias deben revisarse antes de distribuir una APK.
