'use strict';

// Test de autoevaluación: 13 preguntas con explicación y enlace de repaso.
(function () {
  const { mk } = window.Academy;
  const QUESTIONS = [
    {
      id: 'epc-len', question: '¿Cuántos bits tiene un EPC?',
      options: ['32 bits', '64 bits', '96 bits', '128 bits'], answer: 2,
      lesson: 'epc',
      why: 'El EPC estándar del laboratorio tiene 96 bits (24 dígitos hexadecimales). SGTIN-96 empaqueta GTIN y serial en esas tres palabras de 32 bits.',
    },
    {
      id: 'sgtin-header', question: '¿Qué cabecera identifica a un SGTIN-96?',
      options: ['0x00', '0x30', '0xE2', '0xFF'], answer: 1,
      lesson: 'epc',
      why: 'La cabecera de SGTIN-96 es 0x30 (8 bits). Por eso el ejemplo GS1 3074257B... empieza por 30; E280... es otro esquema (por ejemplo SGTIN-198) y el gateway lo publica con uri null.',
    },
    {
      id: 'partition', question: '¿Para qué sirve el campo partition de SGTIN-96?',
      options: [
        'Elige la frecuencia de la antena',
        'Reparte los 44 bits centrales entre prefijo de empresa y referencia de artículo',
        'Indica el QoS del mensaje MQTT',
        'Es el número de serie del lector',
      ],
      answer: 1, lesson: 'epc',
      why: 'Hay 7 particiones (0..6). Cada una fija cuántos bits y dígitos usa el prefijo de empresa; el resto de los 44 bits es la referencia de artículo. Los 38 bits finales son siempre el serial.',
    },
    {
      id: 'llrp-header', question: '¿Cuántos bytes mide la cabecera de un mensaje LLRP?',
      options: ['4 bytes', '6 bytes', '10 bytes', '16 bytes'], answer: 2,
      lesson: 'llrp',
      why: 'La cabecera son 10 bytes: 2 de reservado+versión+tipo, 4 de longitud total y 4 de Message ID. Llrp.HEADER_LEN lo deja explícito en el código.',
    },
    {
      id: 'llrp-report', question: '¿Qué tipo de mensaje LLRP lleva un lote de lecturas del lector al host?',
      options: ['ADD_ROSPEC (20)', 'START_ROSPEC (22)', 'RO_ACCESS_REPORT (61)', 'KEEPALIVE (62)'],
      answer: 2, lesson: 'llrp',
      why: 'RO_ACCESS_REPORT (61) contiene parámetros TagReportData (TLV 240) con TV de EPC, antena, RSSI, primera vez y contador. START_ROSPEC (22) es una orden del host.',
    },
    {
      id: 'rospec', question: 'Con una ROSpec en estado ACTIVE, ¿qué comando es legal?',
      options: ['ENABLE_ROSPEC', 'START_ROSPEC', 'STOP_ROSPEC', 'DELETE_ROSPEC desde el host'],
      answer: 2, lesson: 'llrp',
      why: 'La tabla del laboratorio define tres transiciones legales: ENABLE desde DISABLED, START desde INACTIVE y STOP desde ACTIVE. Cualquier otra devuelve M_FieldError.',
    },
    {
      id: 'wildcard', question: 'En un filtro MQTT, ¿qué significa el wildcard +?',
      options: [
        'Todos los niveles restantes del topic',
        'Exactamente un nivel del topic',
        'Cero o más caracteres dentro de un nivel',
        'Cualquier QoS mayor que cero',
      ],
      answer: 1, lesson: 'mqtt',
      why: 'El signo + ocupa exactamente un nivel: rfid/+/reads casa rfid/reader-01/reads pero no rfid/a/b/reads. El # solo puede ir al final y cubre los niveles restantes.',
    },
    {
      id: 'qos-reads', question: '¿Por qué las lecturas RFID se publican con QoS 0?',
      options: [
        'Porque MQTT 5 no permite QoS 1 en topics con JSON',
        'Porque son datos de alta frecuencia y se prefiere perder alguno antes que acumular latencia; si el consumidor no sigue el ritmo, se nota',
        'Porque QoS 0 garantiza exactamente una entrega',
        'Porque el broker no sabe hacer PUBACK',
      ],
      answer: 1, lesson: 'mqtt',
      why: 'Un lector puede emitir lotes cada 500 ms: QoS 0 es “como mucho una vez”. El laboratorio lo usa a propósito para que se vea la diferencia entre eventos de alta frecuencia y comandos/estado que sí necesitan QoS 1.',
    },
    {
      id: 'retained', question: '¿Qué topic del contrato debe ser retained y cuál no?',
      options: [
        'reads y cmd retained; status no',
        'status, field y config retained; reads y cmd no',
        'Todos retained para no perder nada',
        'Ninguno retained; MQTT no guarda mensajes',
      ],
      answer: 1, lesson: 'mqtt',
      why: 'status/field/config describen el estado actual y un panel que llega tarde debe verlos al instante. reads es un flujo de eventos (retained duplicaría un lote viejo) y cmd es una orden que caduca.',
    },
    {
      id: 'rospec-birth', question: 'Tras ADD_ROSPEC, ¿en qué estado nace la ROSpec y qué comando la habilita?',
      options: [
        'Nace INACTIVE y se habilita con START_ROSPEC',
        'Nace DISABLED y se habilita con ENABLE_ROSPEC',
        'Nace ACTIVE y se para con STOP_ROSPEC',
        'Nace DISABLED y se habilita con START_ROSPEC',
      ],
      answer: 1, lesson: 'rospec',
      why: 'ADD_ROSPEC crea la ROSpec en DISABLED. ENABLE_ROSPEC la pasa a INACTIVE; solo entonces START_ROSPEC puede llevarla a ACTIVE. El emulador lo hace con la misma tabla que RoSpecStateMachine.',
    },
    {
      id: 'rospec-disable', question: '¿Desde qué estado es legal DISABLE_ROSPEC?',
      options: ['Solo desde ACTIVE', 'Solo desde INACTIVE', 'Desde DISABLED o INACTIVE', 'Desde cualquier estado'],
      answer: 1, lesson: 'rospec',
      why: 'DISABLE_ROSPEC es la vuelta INACTIVE → DISABLED. Desde ACTIVE hay que hacer primero STOP_ROSPEC; desde DISABLED ya está deshabilitada y devuelve M_FieldError (101).',
    },
    {
      id: 'rospec-tlv', question: '¿Qué parámetro TLV de ROSpec agrupa las antenas y el InventoryParameterSpec?',
      options: ['ROBoundarySpec (178)', 'AISpec (183)', 'ROReportSpec (237)', 'ROAccessReport (61)'],
      answer: 1, lesson: 'rospec',
      why: 'AISpec (183) lleva la lista de antenas, su AISpecStopTrigger (184) y uno o más InventoryParameterSpec (186). ROBoundarySpec fija inicio/fin y ROReportSpec decide cuándo y qué se informa.',
    },
    {
      id: 'java-link', question: '¿Qué clase Java conecta un EPC hexadecimal con una URI GS1 legible?',
      options: ['VirtualLlrpReader', 'Sgtin96', 'LabProperties', 'LlrpEducationService'], answer: 1,
      lesson: 'java',
      why: 'Sgtin96.fromHex(hex).tagUri() parsea los 96 bits y devuelve urn:epc:tag:sgtin-96:... . MqttGateway la usa al convertir cada TagRead a JSON y EducationController la expone en /api/education/epc/{hex}.',
    },
  ];

  let selected = {};
  let checked = false;

  function updateProgress() {
    const answered = Object.keys(selected).length;
    const progress = document.getElementById('quizProgress');
    if (progress) {
      progress.textContent = `${answered}/${QUESTIONS.length} respondidas`;
    }
  }

  function renderQuiz() {
    const box = document.getElementById('quiz');
    if (!box) {
      return;
    }
    box.replaceChildren();
    QUESTIONS.forEach((question, index) => {
      const card = mk('div', 'question');
      card.dataset.id = question.id;
      const title = mk('p', 'question-title');
      title.append(mk('span', null, `${String(index + 1).padStart(2, '0')}.`), document.createTextNode(question.question));
      card.append(title);
      const opts = mk('div', 'options');
      const buttons = [];
      question.options.forEach((optionText, optionIndex) => {
        const button = mk('button', 'option', `${String.fromCharCode(65 + optionIndex)}. ${optionText}`);
        button.type = 'button';
        button.setAttribute('aria-pressed', String(selected[question.id] === optionIndex));
        if (selected[question.id] === optionIndex) {
          button.classList.add('selected');
        }
        if (checked) {
          button.disabled = true;
          button.setAttribute('aria-pressed', String(selected[question.id] === optionIndex));
          if (optionIndex === question.answer) {
            button.classList.add('correct-option');
          } else if (selected[question.id] === optionIndex) {
            button.classList.add('wrong-option');
          }
        }
        button.addEventListener('click', () => {
          if (checked) {
            return;
          }
          selected[question.id] = optionIndex;
          buttons.forEach((other, i) => {
            other.classList.toggle('selected', i === optionIndex);
            other.setAttribute('aria-pressed', String(i === optionIndex));
          });
          updateProgress();
        });
        buttons.push(button);
        opts.append(button);
      });
      card.append(opts);
      const explanation = mk('div', 'explanation');
      const isCorrect = selected[question.id] === question.answer;
      if (checked) {
        card.classList.add('checked', isCorrect ? 'correct' : 'wrong');
        explanation.append(
          mk('b', null, isCorrect ? '✓ Correcto. ' : `✗ Respuesta correcta: ${String.fromCharCode(65 + question.answer)}. `),
          document.createTextNode(`${question.why} `),
        );
        const link = mk('a', null, 'Repasar lección →');
        link.href = `#${question.lesson}`;
        link.addEventListener('click', (event) => {
          event.preventDefault();
          window.Academy.showTab(question.lesson, true);
        });
        explanation.append(link);
      } else {
        explanation.append(document.createTextNode(question.why));
      }
      card.append(explanation);
      box.append(card);
    });
    updateProgress();
  }

  function checkQuiz() {
    checked = true;
    const score = QUESTIONS.filter((q) => selected[q.id] === q.answer).length;
    const badge = document.getElementById('quizScore');
    if (badge) {
      badge.textContent = `${score}/${QUESTIONS.length} aciertos`;
      badge.className = `badge ${score === QUESTIONS.length ? 'ok' : score >= 7 ? 'warn' : 'err'}`;
    }
    renderQuiz();
  }

  function resetQuiz() {
    selected = {};
    checked = false;
    const badge = document.getElementById('quizScore');
    if (badge) {
      badge.textContent = '';
      badge.className = 'badge';
    }
    renderQuiz();
  }

  function initChallenges() {
    const check = document.getElementById('quizCheck');
    if (!check) {
      return;
    }
    check.addEventListener('click', checkQuiz);
    document.getElementById('quizReset').addEventListener('click', resetQuiz);
    renderQuiz();
  }

  window.ChallengesLab = { questions: QUESTIONS.length };
  if (typeof document !== 'undefined') {
    initChallenges();
  }
})();
