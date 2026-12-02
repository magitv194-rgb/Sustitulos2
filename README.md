# Sustitulos2

APK Android para usar un TV Box como intermediario USB y controlar un celular Android con teclado y mouse.

## Objetivo

- Teclado y mouse conectados por USB al TV Box.
- Celular conectado por USB al TV Box.
- Sustitulos2 instalada en el TV Box.
- ADB directo por USB para enviar entradas al celular.
- No se incluye transmisión de pantalla.

## Estado 0.2.0

- Proyecto Android y compilación automática de APK debug.
- Integración de la biblioteca Kadb para ADB directo por USB.
- Búsqueda de dispositivos con interfaz ADB y solicitud del permiso USB.
- Conexión ADB y lectura de resolución del celular.
- Captura inicial de teclas, clic principal del mouse y rueda para enviar comandos de entrada.

## Limitaciones de esta primera prueba

El control todavía es experimental. La aplicación debe permanecer abierta y enfocada para recibir el teclado y el mouse. El movimiento continuo del puntero y el arrastre del mouse todavía necesitan completarse. El funcionamiento depende de que el TV Box pueda actuar como USB Host, de un cable de datos y de que el celular tenga Depuración USB habilitada y autorice la clave ADB.

## Compilar

GitHub Actions compila `app-debug.apk` en cada cambio de `main`. El archivo se publica como artefacto `Sustitulos2-debug`.

## Licencia

Kadb se distribuye bajo Apache-2.0. Se conserva como dependencia externa.
