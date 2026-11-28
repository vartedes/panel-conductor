# Panel Conductor

App Android que lee **Uber** y **Picap** mientras trabajas y te muestra en tiempo real cuánto llevas hoy y en la semana, por app y en total.

- **Hoy / Semana:** total de cada app (cuando la app muestra su propio total se usa ese dato; si no, se suman los viajes detectados), saldos de billetera y Pica$h, gastos y lo que te queda.
- **Jornada:** cuenta los km con el GPS aunque la pantalla esté apagada.
- **Viajes:** lista de viajes detectados y ofertas vistas, y viajes manuales (InDriver por ahora).
- **Calcular:** si un viaje vale la pena según tus costos y tu meta por km.
- **Lector:** estado del permiso de accesibilidad y modo diagnóstico para grabar pantallas cuando una app cambie.

Solo lee la pantalla: no toca ni acepta nada. Los datos se guardan en el celular.

Descarga el APK en **Releases**.

## Firma fija (para que las actualizaciones se instalen encima)

Agrega en *Settings → Secrets and variables → Actions* los secretos `KEYSTORE_B64` y `KEYSTORE_PASSWORD`. Sin ellos el APK se firma con una llave de depuración distinta en cada compilación.
