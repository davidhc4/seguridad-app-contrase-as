# Seguridad

Seguridad es una aplicación Android nativa para guardar y gestionar credenciales localmente. La interfaz y las instrucciones de esta página están en español.

## Requisitos de compilación

- JDK 17 o posterior.
- Gradle 8.11.1 (incluido mediante Gradle Wrapper).
- Android SDK con Android 15 (API 35) y Build Tools 35.0.0.
- Android 8.0 (API 26) o posterior para instalar la aplicación.

Desde este directorio, compila el APK de depuración con:

```sh
./gradlew --no-daemon assembleDebug lintDebug
```

El APK se genera en `app/build/outputs/apk/debug/app-debug.apk`. El Wrapper descarga Gradle 8.11.1 si aún no está disponible localmente.

## Funciones

- Crear, editar, borrar, buscar y revelar credenciales desde la bóveda.
- Generar contraseñas con un generador criptográficamente seguro.
- Desbloquear con la credencial del dispositivo y biometría cuando esté disponible.
- Guardar la bóveda cifrada en almacenamiento privado de la aplicación, excluido de las copias de seguridad de Android.
- Ofrecer el servicio oficial de Autocompletar de Android para guardar, actualizar y rellenar credenciales en aplicaciones nativas compatibles y en dominios HTTPS reconocidos por Chrome del sistema.

El uso de Autocompletar depende de que el usuario habilite Seguridad como servicio de Autocompletar en los ajustes de Android y de que la aplicación de destino exponga campos compatibles. Para otros contextos, las credenciales se gestionan manualmente. Seguridad no usa superposiciones ni necesita conectividad de red.

## Primera configuración

1. Configura un bloqueo de pantalla seguro (PIN, patrón o contraseña), instala el APK y abre Seguridad.
2. En Seguridad, pulsa **Activar Autorrelleno** y selecciona la app en los ajustes de Android; también puedes elegir Seguridad desde **Ajustes → Contraseñas y cuentas → Servicio de autorrelleno**. Los nombres del menú varían según el fabricante.
3. En Chrome preinstalado versión 135 o posterior, abre **⋮ → Configuración → Servicios de Autocompletar → Autocompletar con otro servicio**, elige Seguridad y reinicia Chrome si lo solicita. Consulta la [ayuda oficial de Chrome](https://support.google.com/chrome/answer/142893/).
4. Para probar el APK de depuración, usa credenciales ficticias.

Al guardar desde Autocompletar, Seguridad usa como etiqueta visible el nombre de la app o el hostname del sitio. Puedes editar esa etiqueta en la bóveda; las actualizaciones posteriores de esa credencial conservan la etiqueta existente.

## Verificación

La compilación local de esta versión con `./gradlew --no-daemon assembleDebug lintDebug` finalizó correctamente. GitHub Actions ejecuta el mismo comando con Android SDK 35 y Java 17.

Se intentó arrancar un emulador Android 11 (API 30) x86_64 con emulación por software y una partición de datos de 768 MB. El emulador se cerró antes de iniciar Android porque el entorno no tenía suficiente espacio libre para el AVD. No se instaló ni se ejecutó la aplicación en un emulador o dispositivo. La imagen AOSP elegida tampoco incluye Chrome; la prueba de Chrome requiere un dispositivo compatible o una imagen Play Store. Por tanto, las pruebas de extremo a extremo descritas abajo siguen pendientes.

### Prueba manual de extremo a extremo pendiente

Para aceptar una versión en un dispositivo Android 8.0 o posterior, ejecutar y registrar estos casos con una aplicación de prueba nativa que exponga hints de Autocompletar y con el Chrome preinstalado del dispositivo. El llenado web usa el esquema reportado por Android y solo está disponible desde Android 9 (API 28); la bóveda y Autocompletar nativo admiten Android 8 (API 26):

1. Habilitar Seguridad en Ajustes de Android → Contraseñas y cuentas/Autocompletar (el nombre del menú varía según el fabricante). Crear una clave con etiqueta, usuario y contraseña; cerrarla y volver a abrirla; confirmar búsqueda, edición, revelado y borrado.
2. Bloquear el acceso y probar autenticación con PIN/patrón/contraseña del dispositivo y, si está configurada, biometría. Repetir cancelando o fallando la autenticación y comprobar que no se revela ni rellena ningún secreto.
3. Generar varias contraseñas y confirmar longitud y mezcla de caracteres, sin esperar un patrón de caracteres idéntico entre ejecuciones.
4. En un formulario nativo compatible, guardar una credencial mediante el aviso del sistema y confirmar que luego puede rellenarse; enviar una contraseña cambiada y confirmar actualización. Probar también una aplicación/contexto que no declare campos compatibles y comprobar que no aparece una sugerencia.
5. En Chrome preinstalado, probar guardar/actualizar y rellenar en un sitio HTTPS; repetir con otro dominio y confirmar que no hay coincidencia cruzada. Probar HTTP y un contexto ajeno a Chrome y confirmar que no se sugieren credenciales web.
6. Reiniciar la aplicación y el dispositivo y comprobar persistencia. Revisar que no hay secretos en la interfaz de sugerencias antes de autenticar y que la app sigue funcionando sin red.

Registrar modelo, versión/API de Android, navegador, aplicación nativa de prueba y resultado por caso. Esta lista define una verificación pendiente; no indica que estos casos se hayan ejecutado.
