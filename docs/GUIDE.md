# Guía · RFID ↔ MQTT con Java

Esta guía acompaña a la [ruta interactiva](../src/main/resources/static/learn/index.html) y al
[README](../README.md). Está pensada para impartir un taller de 45–90 minutos, una unidad didáctica de
varias sesiones o una actividad de autoaprendizaje guiado.

## 1. Público y requisitos

- **Perfil recomendado:** formación profesional de informática, grado de ingeniería, ciclos de
  electrónica/comunicaciones o personas con nociones básicas de programación.
- **Conocimientos previos mínimos:** qué es una variable, un JSON y una dirección IP/puerto. No hace
  falta experiencia previa con RFID, MQTT, Java avanzado ni Docker para las lecciones de la ruta interactiva.
- **Para el laboratorio opcional:** JDK 27 + Maven 3.9 + Docker (ver README). Si no hay Docker, el
  panel no puede hablar con un broker local, pero la ruta interactiva y los simuladores funcionan igual.

## 2. Objetivos de aprendizaje

Al terminar, el estudiante debería poder:

1. **Explicar** qué es un EPC y descomponer un SGTIN-96 en cabecera, filtro, partición, prefijo de
   empresa, referencia de artículo y serial, convirtiéndolo a URI GS1.
2. **Leer** una trama LLRP 2.0: cabecera de 10 bytes, intercambio de versión (Ver = 2 y Ver = 3),
   parámetros TLV/TV, `SET_READER_CONFIG`/`C1G2Filter` y el intercambio
   `ADD/DELETE/ENABLE/START/STOP_ROSPEC` ↔ `RO_ACCESS_REPORT`.
3. **Describir** cómo un lector RFID se comporta como servidor TCP y cómo un bridge traduce sus
   objetos Java a mensajes MQTT.
4. **Elegir** QoS, retained y sesión persistente según el tipo de dato (lecturas de alta frecuencia,
   estado, configuración y comandos).
5. **Aplicar** wildcards MQTT (`+`, `#`), `noLocal` y el patrón petición/respuesta con
   `responseTopic` + `correlationData`.
6. **Relacionar** cada concepto con la clase Java que lo implementa y saber dónde probar o modificar
   su comportamiento.
7. **Diagnosticar** situaciones típicas: el panel no ve lectores, las lecturas no llegan, un tag no
   aparece al bajar la potencia o un comando falla porque la ROSpec está en otro estado.

## 3. Mapa de la ruta interactiva

| Lección | Contenido clave | Evidencia de comprensión |
|---|---|---|
| **Inicio** | Flujo etiqueta → lector → bridge → broker → panel; roles de cada pieza | Explicar el diagrama con tus palabras |
| **EPC** | 96 bits, SGTIN-96, 7 particiones, URI GS1; desglosador y constructor | Desglosar `3074257BF7194E4000001A85` y construir otro |
| **LLRP** | Cabecera, TLV/TV, mensajes, máquina de estados de ROSpec; visor y constructor | Identificar campos de `START_ROSPEC` y `RO_ACCESS_REPORT` |
| **ROSpec** | Esquema TLV (`ROBoundarySpec`, `AISpec`, `ROReportSpec`), 4 transiciones legales y constructor de `ADD_ROSPEC` | Recorrer el ciclo `ADD → ENABLE → START → STOP → DISABLE → DELETE` y explicar cada estado |
| **MQTT** | Suscripciones, wildcards, QoS, retained, LWT, `noLocal`, `responseTopic` | Simular el contrato del laboratorio y predecir entregas |
| **Java** | Mapa de paquetes y recorrido por las clases reales | Localizar dónde se parsea el EPC y dónde se publica MQTT |
| **Retos** | Test de 13 preguntas + retos de laboratorio | ≥ 10/13 en el test y resolver al menos 3 retos |

## 4. Plan de sesión de 45 minutos

| Tiempo | Actividad | Dinámica |
|---|---|---|
| 0–5 min | **Enganche:** ¿cómo sabe una tienda que una camiseta concreta salió de la trastienda? Presentar el flujo de la ruta interactiva | Pregunta abierta y lluvia de ideas |
| 5–12 min | **EPC:** desglosar el ejemplo GS1 y construir uno con otra partición | Individual o parejas; comparar resultados |
| 12–19 min | **LLRP:** abrir `START_ROSPEC` y `RO_ACCESS_REPORT`; pedir que localicen el EPC dentro del hex | Parejas; puesta en común de offsets y bytes |
| 19–27 min | **ROSpec:** recorrer las cuatro transiciones legales, provocar un error y construir `ADD_ROSPEC` | Simulador de la pestaña ROSpec; comparar con `RoSpecStateMachine` |
| 27–36 min | **MQTT:** simular el arranque, publicar un comando, activar LWT y suscribir un cliente nuevo | Demostración guiada + predicción “¿quién recibe qué?” |
| 36–42 min | **Java:** recorrer la pipeline y abrir una clase real; relacionar cada etapa con su archivo | Explicación guiada con preguntas |
| 42–45 min | **Retos:** test de conceptos y uno o dos retos de laboratorio | Individual; comentar errores frecuentes |

### Variante de 90 minutos o dos sesiones

1. Añadir el laboratorio real: `docker compose up -d`, `mvn spring-boot:run`, abrir el panel y seguir
   la ruta guiada (conectar, escenario, inventario, inspeccionar EPC, bajar potencia, inspeccionar bus).
2. Practicar `mosquitto_pub`/`mosquitto_sub` lanzando comandos (`start`, `stop`, `disable`, `enable`) y
   comparando con la UI y el estado de la ROSpec.
3. Pedir que resuelvan el orden de la secuencia de uso de una ROSpec con el simulador y que expliquen por
   qué `START_ROSPEC` falla en `DISABLED` o `DISABLE_ROSPEC` falla en `ACTIVE`.
4. Como cierre, un reto cooperativo: “añade un nuevo mensaje LLRP o un topic MQTT y demuéstralo con un test”.

## 5. Preguntas para debatir

- ¿Por qué un lector RFID es el **servidor** TCP y no el cliente? ¿Qué cambia al conectar un lector físico?
- ¿Por qué `reads` va con QoS 0 y `status` con QoS 1? ¿Qué se pierde y qué se gana en cada caso?
- ¿Qué diferencia hay entre `retained` y sesión persistente? ¿Pueden sustituirse uno al otro?
- Si el broker publica `OFFLINE`, ¿cómo sé si el bridge se ha parado limpiamente o ha muerto?
- ¿Por qué el panel no habla HTTP para leer tags? ¿Qué ventajas e inconvenientes tiene ser “un cliente MQTT más”?
- ¿Por qué el EPC no se guarda como texto en el aire? ¿Qué papel juega SGTIN-96 y qué ocurre con otros EPC?
- ¿Por qué `ADD_ROSPEC` no arranca el inventario por sí sola? Describí los tres estados y las cuatro
  transiciones legales de una ROSpec.
- ¿Qué diferencia hay entre `ROBoundarySpec`, `AISpec` y `ROReportSpec`? ¿Dónde colocarías una antena
  nueva y dónde el campo que quieres en cada informe?
- Si el lector responde `LLRPStatus 101` a un `START_ROSPEC`, ¿qué comprobarías y cómo lo depurarías?
- ¿Qué parte del proyecto cambiarías si tuvieras que añadir 100 lectores? ¿Dónde está el cuello de botella?

## 6. Actividades y evaluación

### Rúbrica sugerida (100 %)

| Criterio | Peso | Nivel excelente | Nivel básico |
|---|---:|---|---|
| Conceptos EPC/SGTIN-96 | 20 % | Desglosa y construye sin ayuda, explica particiones | Lee un EPC pero duda con particiones |
| LLRP | 25 % | Identifica cabecera, TLV/TV y estados; relaciona con Java | Reconoce mensajes pero no tree/estados |
| MQTT 5 | 25 % | Predice entregas con QoS/retained/LWT/noLocal y petición-respuesta | Reconoce topics y QoS básicos |
| Java y trazabilidad | 20 % | Sitúa cada etapa en su clase/método y propone cambio con test | Nombra clases principales |
| Actitud y depuración | 10 % | Formula hipótesis y verifica con herramientas (bus, logs, tests) | Necesita guía constante |

### Preguntas de salida (ticket de salida)

1. Escribe en una frase qué ocurre entre que un tag entra en el campo RF y aparece en el panel.
2. ¿Qué bytes de cabecera y qué tipo tendría un mensaje para parar el inventario? ¿Qué estado legal debe tener la ROSpec?
3. Nombra los tres hijos obligatorios de una ROSpec y di qué decide cada uno.
4. ¿Qué tres cosas guarda el broker por ti si configuras bien `status`? (Retained, LWT y sesión persistente.)
5. ¿En qué archivo Java buscarías si un EPC llega con `uri: null`?

## 7. Adaptaciones

- **Sin ordenador por estudiante:** proyectar la ruta interactiva y pedir que predicen el resultado antes de pulsar.
- **Sin Docker:** usar la ruta interactiva (todos los simuladores son locales) y las pruebas `mvn test` que no
  requieren Testcontainers (`MqttContractTest` se omite automáticamente si no hay Docker).
- **Online asíncrono:** enlazar la ruta interactiva de GitHub Pages; cada lección es autocontenida y los retos
  se pueden corregir con el propio test.
- **Avanzado:** pedir una contribución siguiendo las convenciones del repo (`feat:`/`fix:`/`test:`,
  Checkstyle, cobertura >70 %, test nuevo para lógica nueva).

## 8. Problemas frecuentes en el aula

| Síntoma | Causa habitual | Solución |
|---|---|---|
| El panel no conecta | Mosquitto no está levantado o el puerto 9001 no está publicado | `docker compose up -d`, revisar `http://localhost:8080` y la URL `ws://localhost:9001` |
| No aparece ningún lector | Aún no ha llegado un `status` retained | Esperar unos segundos o pulsar “Conectar” de nuevo |
| `uri: null` en una lectura | El EPC no es SGTIN-96 | Normal: el campo `epc` sigue siendo válido; usar el inspector o la ruta interactiva |
| El comando `start` responde `ok:false` | LLRP no está listo o la ROSpec está en estado incorrecto | Revisar `status`; si está `ROSPEC_DISABLED`, enviar `enable` antes de `start` |
| `disable` responde `ok:false` | La ROSpec está `ACTIVE` o `DISABLED` | Parar primero con `stop`; solo `INACTIVE` admite `DISABLE_ROSPEC` |
| `ADD_ROSPEC` malformada | Falta un hijo obligatorio o una longitud no cuadra | La validación devuelve `M_FieldError`; comparar con el esquema de `/api/learning/llrp/schema` |
| Tras bajar la potencia casi no hay lecturas | Potencia de 6 dBm reduce alcance y RSSI | Subir potencia o usar `sim {"action":"power","antenna":0,"dbm":27}` |

## 9. Recursos del repositorio

- **Ruta interactiva estática:** `src/main/resources/static/learn/` (sirve en GitHub Pages y en `/learn/index.html`).
- **Contrato técnico y diagramas:** [README](../README.md).
- **Bytes congelados de LLRP y validación de ROSpec:** `src/test/java/dev/jpje/rfidmqtt/LlrpWireFormatTest.java`.
- **Máquina de estados de ROSpec:** `src/main/java/dev/jpje/rfidmqtt/llrp/RoSpecStateMachine.java` y `src/test/java/dev/jpje/rfidmqtt/reader/RoSpecStateMachineTest.java`.
- **Plan de frames y esquema LLRP:** `GET /api/learning/llrp/rospec?roSpecId=1` y `GET /api/learning/llrp/schema`.
- **Vector del estándar GS1:** `src/test/java/dev/jpje/rfidmqtt/Sgtin96Test.java`.
- **Contrato MQTT real:** `src/test/java/dev/jpje/rfidmqtt/MqttContractTest.java`.
- **API didáctica:** `src/main/java/dev/jpje/rfidmqtt/learning/`.
- **Despliegue:** `render.yaml` y `.github/workflows/pages.yml`.

## 10. Licencia

GPL-3.0-only. Puedes reutilizar, adaptar y compartir el material manteniendo la misma licencia.
