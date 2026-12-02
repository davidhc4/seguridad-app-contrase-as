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
- Organizar claves por categoría y Favoritos, elegir servicios desde un catálogo sin conexión y ver sus iconos. La elección del catálogo solo añade metadatos visibles; las claves creadas manualmente conservan el origen vacío y no se vuelven rellenables por elegir una marca.
- Revisar localmente contraseñas reutilizadas y señales heurísticas de debilidad. La revisión no envía datos a la red.
- Generar contraseñas con un generador criptográficamente seguro.
- Elegir en el primer desbloqueo entre biometría disponible y la credencial segura del dispositivo. Seguridad recuerda la opción después de autenticar correctamente y la ofrece al volver a la app; cancelar mantiene la bóveda bloqueada y no repite el diálogo en bucle.
- Guardar la bóveda cifrada en almacenamiento privado de la aplicación, excluido de las copias de seguridad de Android.
- Crear copias cifradas en una ubicación elegida por el usuario e importar una copia tras revisar el resumen de altas, duplicados y conflictos. Las copias usan una contraseña propia de 12 a 128 caracteres y cifrado autenticado; al importar, las claves se combinan sin sobrescribir cuentas en conflicto.
- Mostrar **Ajustes** solo después de desbloquear la bóveda; desde ahí se puede abrir con la pestaña inferior o deslizando horizontalmente entre Bóveda y Ajustes. La configuración queda cerrada mientras la bóveda está bloqueada.
- Cambiar entre apariencia **Claro** y **Oscuro** desde **Ajustes → Apariencia**; la selección persiste entre reinicios. La primera apertura sigue el tema del sistema hasta que eliges un modo.
- Ver en **Ajustes → Acerca de** el distintivo compartido de Bolsillo y Placas, el nombre de la app y la versión instalada.
- Ofrecer el servicio oficial de Autocompletar de Android para guardar, actualizar y rellenar credenciales en aplicaciones nativas compatibles y en dominios HTTPS reconocidos por Chrome del sistema.

El uso de Autocompletar depende de que el usuario habilite Seguridad como servicio de Autocompletar en los ajustes de Android y de que la aplicación de destino exponga campos compatibles. Para otros contextos, las credenciales se gestionan manualmente. Seguridad no usa superposiciones. La bóveda funciona sin conexión; la red solo se usa si eliges **Ajustes → Actualizaciones → Buscar actualizaciones**.

## Primera configuración

1. Configura un bloqueo de pantalla seguro (PIN, patrón o contraseña), instala el APK y abre Seguridad. En el primer desbloqueo, elige un método disponible y autentícate; la app lo recordará solo después de validar la identidad. Si cancelas, la bóveda permanece bloqueada y puedes volver a intentarlo manualmente.
2. Desbloquea la bóveda y abre **Ajustes → Autorrelleno**. Pulsa **Activar Autorrelleno** y selecciona la app en los ajustes de Android; también puedes elegir Seguridad desde **Ajustes → Contraseñas y cuentas → Servicio de autorrelleno**. Los nombres del menú varían según el fabricante.
3. En Chrome preinstalado versión 135 o posterior, abre **⋮ → Configuración → Servicios de Autocompletar → Autocompletar con otro servicio**, elige Seguridad y reinicia Chrome si lo solicita. Consulta la [ayuda oficial de Chrome](https://support.google.com/chrome/answer/142893/).
4. Para probar el APK de depuración, usa credenciales ficticias.

Al guardar desde Autocompletar, Seguridad usa como etiqueta visible el nombre de la app o el hostname del sitio. Puedes editar esa etiqueta en la bóveda; las actualizaciones posteriores de esa credencial conservan la etiqueta existente.

## Actualizaciones y versiones

En **Ajustes → Actualizaciones**, pulsa **Buscar actualizaciones** para consultar la versión estable más reciente en GitHub. Seguridad verifica que la versión sea posterior y que el APK coincida con su resumen SHA-256, el identificador de la app y el certificado de firma instalado. La descarga, si existe una versión nueva, termina abriendo el instalador de Android; tú decides si continúas. Android puede pedir permiso para que Seguridad solicite la instalación. La app no busca ni instala actualizaciones al abrirse.

La página directa de [Lanzamientos de Seguridad](https://github.com/davidhc4/seguridad-app-contrase-as/releases) muestra el APK firmado más reciente y su archivo `.sha256`. Descarga ambos en la misma carpeta para comprobar el resumen con `sha256sum -c seguridad-v1.5.1.apk.sha256`. La versión publicada es `v1.5.1` (`versionCode` `7`). [Descargar el APK firmado](https://github.com/davidhc4/seguridad-app-contrase-as/releases/download/v1.5.1/seguridad-v1.5.1.apk).

Una actualización firmada con la misma clave y el mismo `applicationId` conserva la bóveda cifrada del dispositivo. La versión de depuración usa otra firma y Android no permite actualizarla directamente con el APK estable; Seguridad no migra datos entre firmas. Usa solo datos ficticios en la versión de depuración. Si necesitas conservar alguna clave de una instalación de prueba, recupérala manualmente antes de desinstalarla; no hay migración automática.

### Publicación para mantenedores

Para cada versión, incrementa tanto `versionName` como `versionCode` en `app/build.gradle` (esta versión configura `1.5.1` / `7`) y crea en `main` la etiqueta estable coincidente (`v1.5.1`). Desde la rama `main`, despacha **Android build and release** con el input `tag` exacto. El flujo comprueba que la etiqueta pertenezca a `main` y que el APK tenga el paquete, versión, código y certificado de firma esperados; publica `seguridad-<tag>.apk` y su archivo `.sha256`.

El flujo puede construir y firmar el APK con los secretos de Actions `ANDROID_RELEASE_KEYSTORE_BASE64` y `ANDROID_RELEASE_KEYSTORE_PASSWORD` (alias fijo `seguridad-release`). Como alternativa, puedes pasar el input opcional `apk_ref` con el valor exacto `release-apks/<tag>` y guardar el APK ya firmado como `seguridad-<tag>.apk` en la raíz de esa rama pública de staging. Esa ruta no necesita la clave privada en GitHub; el flujo verifica el APK contra la huella de firma fijada antes de publicarlo. Mantén la misma clave para las actualizaciones futuras y no la guardes en el repositorio.

## Verificación

La versión publicada `1.5.1` (`versionCode` `7`) pasó el build y lint de depuración y las comprobaciones de publicación firmada en Actions [46813339572](https://github.com/davidhc4/seguridad-app-contrase-as/actions/runs/46813339572). El APK descargado coincide con el resumen publicado `1f9112ae758a128c543b3bbd22e7cd6c034056bcd8a51d5ee527134afe8bde88`; `apksigner` verificó el certificado estable de Seguridad (`2e10b581a13d357071a30c2c3fd0eaea8111a3713a5e980a012edfd48e0b55a4`). Pruebas temporales de host verificaron el cifrado y descifrado de copias, generación aleatoria de sal y nonce, borrado del arreglo de contraseña, rechazo de contraseña incorrecta y datos alterados, y límites de tamaño y contraseña. Otras comprobaciones de host verificaron coincidencia HTTPS exacta y rechazo de HTTP, subdominios no listados, dominios señuelo, puertos, rutas, usuario/contraseña en URL y consultas. El harness de host del modelo también comprobó valores por defecto para JSON antiguo, metadatos, duplicados y conflictos de restauración, IDs regenerados y rechazo de metadatos mal tipados. Estas pruebas no ejercitan Android Keystore ni el flujo del selector de archivos.

La prueba firmada [46812605611](https://github.com/davidhc4/seguridad-app-contrase-as/actions/runs/46812605611) verificó los hashes, certificados y metadatos de los APK `1.4.0` y `1.5.0`, inició un emulador Android 11 e instaló `1.4.0`. Tras autenticarse con PIN, guardó la clave ficticia `LegacySmoke`; la instalación firmada de `1.5.0` conservó esa clave al actualizarse en el dispositivo. El script también guardó una segunda entrada, pero no pudo confirmar su etiqueta porque la interfaz mostró la categoría sin traducir (`email`) y el selector de prueba no manejó correctamente el campo de nombre. La versión `1.5.1` corrige esas etiquetas de presentación; no se ha repetido el flujo de extremo a extremo en Android con esa versión. Los filtros, detalles, revisión de contraseñas, copias de seguridad y la ruta de actualización a `1.5.1` siguen pendientes de verificación en Android.

Para la versión publicada `1.4.0`, un build limpio firmado, lint y la comprobación de etiqueta pasaron sobre el commit `5d2860b`. El APK declara `com.davidhc4.seguridad`, `versionName` `1.4.0` y `versionCode` `5`; `apksigner` verificó la firma con el certificado estable de Seguridad. El APK descargado desde GitHub coincide byte por byte con el local, su firma conserva el mismo certificado y el SHA-256 publicado coincide: `bbd04dceae969de294de190277d1f8459ac32d0a2b93b30af5e22a55909a6b9f`. La ejecución de Actions [46775254187](https://github.com/davidhc4/seguridad-app-contrase-as/actions/runs/46775254187) completó correctamente el build de depuración, lint y la publicación validada. `v1.4.0` también incorpora transiciones animadas entre Bóveda y Ajustes, animación del cambio Claro/Oscuro y un control de privacidad para permitir capturas solo durante el uso desbloqueado de la app.

La versión publicada `1.3.0` pasó un build limpio de release y `lintRelease` sobre el commit `345c105`. Su ejecución de Actions [46713973924](https://github.com/davidhc4/seguridad-app-contrase-as/actions/runs/46713973924) completó correctamente el build de depuración, lint y la publicación validada.

La [prueba de interfaz de `v1.2.0` en Android 11 (API 30)](https://github.com/davidhc4/seguridad-app-contrase-as/actions/runs/46701792845) comprobó el acceso a Ajustes, el distintivo y la versión en Acerca de, y que cada tema se conserva al volver a abrir la app. La prueba usó una imagen AOSP y cubrió los ajustes de apariencia.

La [prueba de extremo a extremo de `v1.3.0` en Android 11 (API 30)](https://github.com/davidhc4/seguridad-app-contrase-as/actions/runs/46716368336) compiló y verificó el APK de depuración, configuró un PIN de emulador y comprobó que Ajustes permanece oculto hasta desbloquear. También recorrió la elección de PIN, cancelación sin guardar el método ni repetir el diálogo, autenticación correcta con el PIN, preferencia recordada tras reiniciar la app, pestañas y deslizamientos entre Bóveda y Ajustes, y cancelación posterior dejando la bóveda bloqueada. El emulador AOSP no tenía biometría inscrita, por lo que esa ruta y las pruebas de Autocompletar siguen pendientes.

### Prueba manual de extremo a extremo pendiente

Para aceptar una versión en un dispositivo Android 8.0 o posterior, ejecutar y registrar estos casos con una aplicación de prueba nativa que exponga hints de Autocompletar y con el Chrome preinstalado del dispositivo. El llenado web usa el esquema reportado por Android y solo está disponible desde Android 9 (API 28); la bóveda y Autocompletar nativo admiten Android 8 (API 26):

1. Habilitar Seguridad en Ajustes de Android → Contraseñas y cuentas/Autocompletar (el nombre del menú varía según el fabricante). Crear una clave con etiqueta, usuario y contraseña; cerrarla y volver a abrirla; confirmar búsqueda, edición, revelado y borrado.
2. En la primera apertura, probar el selector de método con credencial del dispositivo y, si está disponible, biometría. Comprobar que la selección solo se recuerda tras autenticar correctamente y que se propone tras reiniciar la app. Cancelar cada diálogo y verificar que la bóveda permanece bloqueada y la app no vuelve a abrir el diálogo automáticamente.
3. En **Ajustes → Apariencia**, cambiar entre **Claro** y **Oscuro**, cerrar y volver a abrir la app, y comprobar que la selección queda guardada. En **Acerca de**, comprobar el distintivo compartido y la versión instalada.
4. Generar varias contraseñas y confirmar longitud y mezcla de caracteres, sin esperar un patrón de caracteres idéntico entre ejecuciones.
5. En un formulario nativo compatible, guardar una credencial mediante el aviso del sistema y confirmar que luego puede rellenarse; enviar una contraseña cambiada y confirmar actualización. Probar también una aplicación/contexto que no declare campos compatibles y comprobar que no aparece una sugerencia.
6. En Chrome preinstalado, probar guardar/actualizar y rellenar en un sitio HTTPS; repetir con otro dominio y confirmar que no hay coincidencia cruzada. Probar HTTP y un contexto ajeno a Chrome y confirmar que no se sugieren credenciales web.
7. Reiniciar la aplicación y el dispositivo y comprobar persistencia. Revisar que no hay secretos en la interfaz de sugerencias antes de autenticar y que la bóveda sigue funcionando sin red.
8. Confirmar que abrir Seguridad no inicia una consulta de red. Al pulsar **Ajustes → Actualizaciones → Buscar actualizaciones**, comprobar el estado “al día” y, en una versión de prueba más antigua, la oferta de una release estable válida. Cancelar el instalador y verificar que la versión y la bóveda no cambian; aceptar la actualización firmada y comprobar que la bóveda persiste. Rechazar activos con checksum, etiqueta, paquete, versión o firma inválidos, y probar falta de red.
9. En **Bóveda**, elegir un servicio del catálogo, revisar la etiqueta, icono y categoría, guardar una clave ficticia y confirmar que sigue siendo manual. Probar filtros de categoría y **Favoritos**, marcar y desmarcar una clave, abrir sus detalles y verificar que la contraseña aparece oculta hasta pedir mostrarla. Ejecutar **Revisión** con una contraseña ficticia repetida y otra débil, y confirmar que los resultados nombran las claves implicadas sin actividad de red.
10. En **Ajustes → Copias de seguridad**, crear una copia con una contraseña de prueba de al menos 12 caracteres y guardarla en el selector de archivos. Probar una contraseña incorrecta y un archivo alterado; ambos deben rechazarse sin cambiar la bóveda. Importar la copia válida, revisar el resumen, comprobar que duplicados y conflictos no sobrescriben entradas y que solo se añaden las cuentas nuevas. Cancelar una vista previa y confirmar que no modifica datos.

Registrar modelo, versión/API de Android, navegador, aplicación nativa de prueba y resultado por caso. Esta lista define una verificación pendiente; no indica que estos casos se hayan ejecutado.
