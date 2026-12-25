package lt.oranges.orangtask.tasks

import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import org.junit.Assert.assertEquals
import org.junit.Test

class QuickAddParseTest {
    // a wednesday, the same examples run on web and desktop
    private val now = ZonedDateTime.of(2026, 9, 23, 10, 0, 0, 0, ZoneId.of("America/Argentina/Buenos_Aires"))
    private val format = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    private fun check(input: String, title: String, due: String?, priority: String = "none", rule: String? = null) {
        val parsed = parseQuickAdd(input, now)
        val at = parsed.dueAt?.atZone(now.zone)?.format(format)
        assertEquals(input, listOf(title, due, priority, rule), listOf(parsed.title, at, parsed.priority, parsed.recurrenceRule))
    }

    @Test fun spanish() {
        check("pagar alquiler mañana a las 9", "pagar alquiler", "2026-09-24 09:00")
        check("informe viernes prioridad alta", "informe", "2026-09-25 23:59", "high")
        check("Pagar luz HOY", "Pagar luz", "2026-09-23 23:59")
        check("llamar a Ana pasado mañana", "llamar a Ana", "2026-09-25 23:59")
        check("médico el miércoles 9:30", "médico", "2026-09-23 09:30")
        check("medico miercoles", "medico", "2026-09-23 23:59")
        check("MÉDICO PRÓXIMO MIÉRCOLES", "MÉDICO", "2026-09-30 23:59")
        check("compras sábado", "compras", "2026-09-26 23:59")
        check("compras el sabado que viene", "compras", "2026-09-26 23:59")
        check("entregar en 3 días", "entregar", "2026-09-26 23:59")
        check("entregar en 3 dias", "entregar", "2026-09-26 23:59")
        check("volver en una semana", "volver", "2026-09-30 23:59")
        check("llamar en 2 horas", "llamar", "2026-09-23 12:00")
        check("llamar en media hora", "llamar", "2026-09-23 10:30")
        check("turno la semana que viene", "turno", "2026-09-30 23:59")
        check("turno el mes que viene", "turno", "2026-10-23 23:59")
        check("cena a las 9 de la noche", "cena", "2026-09-23 21:00")
        check("cena mañana 9 de la noche", "cena", "2026-09-24 21:00")
        check("cena esta noche a las 9", "cena", "2026-09-23 21:00")
        check("cena esta noche", "cena", "2026-09-23 20:00")
        check("correr mañana a la mañana", "correr", "2026-09-24 09:00")
        check("correr mañana por la mañana", "correr", "2026-09-24 09:00")
        check("correr a la mañana", "correr", "2026-09-24 09:00")
        check("correr a las 7 de la mañana", "correr", "2026-09-24 07:00")
        check("siesta el lunes a la tarde", "siesta", "2026-09-28 15:00")
        check("reunión a las 15:30 el viernes", "reunión", "2026-09-25 15:30")
        check("reunión mañana 21hs", "reunión", "2026-09-24 21:00")
        check("reunión mañana 5pm", "reunión", "2026-09-24 17:00")
        check("almuerzo a la 1 y media de la tarde", "almuerzo", "2026-09-23 13:30")
        check("tren a las 9 menos cuarto", "tren", "2026-09-24 08:45")
        check("fiesta el 15 de enero", "fiesta", "2027-01-15 23:59")
        check("fiesta el lunes 5 de octubre a las 20", "fiesta", "2026-10-05 20:00")
        check("renovar 1 de marzo de 2028", "renovar", "2028-03-01 23:59")
        check("antes del viernes enviar factura", "enviar factura", "2026-09-25 23:59")
        check("mañana, llamar al banco", "llamar al banco", "2026-09-24 23:59")
        check("regar cada día", "regar", null, "none", "FREQ=DAILY")
        check("regar todos los días a las 9", "regar", "2026-09-24 09:00", "none", "FREQ=DAILY")
        check("regar cada mañana", "regar", null, "none", "FREQ=DAILY")
        check("gimnasio todos los lunes", "gimnasio", null, "none", "FREQ=WEEKLY;BYDAY=MO")
        check("gimnasio cada miércoles", "gimnasio", null, "none", "FREQ=WEEKLY;BYDAY=WE")
        check("gimnasio los lunes y jueves", "gimnasio", null, "none", "FREQ=WEEKLY;BYDAY=MO,TH")
        check("oficina de lunes a viernes", "oficina", null, "none", "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR")
        check("pagar alquiler cada mes", "pagar alquiler", null, "none", "FREQ=MONTHLY")
        check("seguro cada año", "seguro", null, "none", "FREQ=YEARLY")
        check("urgente llamar a mamá", "llamar a mamá", null, "high")
        check("ordenar prioridad media", "ordenar", null, "medium")
        check("ordenar baja prioridad", "ordenar", null, "low")
    }

    @Test fun plainTitlesStayUntouched() {
        check("Comprar pan", "Comprar pan", null)
        check("Llamar a Mar", "Llamar a Mar", null)
        check("Comprar 2 cosas", "Comprar 2 cosas", null)
        check("Viaje de 3 días", "Viaje de 3 días", null)
        check("Viaje a Santo Domingo", "Viaje a Santo Domingo", null)
        check("Tomarse la mañana libre", "Tomarse la mañana libre", null)
        check("Organizar viernes santo", "Organizar viernes santo", null)
        check("Leer el diario", "Leer el diario", null)
        check("Avenida Insurgentes 300", "Avenida Insurgentes 300", null)
        check("Mayo y ketchup", "Mayo y ketchup", null)
        check("Informe del jueves pasado", "Informe del jueves pasado", null)
        check("Preparar informe semanal", "Preparar informe semanal", null)
        check("Ir a la noche de los museos", "Ir a la noche de los museos", null)
    }

    @Test fun english() {
        check("gym tomorrow 5pm", "gym", "2026-09-24 17:00")
        check("call Domingo tomorrow 9am", "call Domingo", "2026-09-24 09:00")
        check("dentist on monday at 9:30", "dentist", "2026-09-28 09:30")
        check("report friday 5pm !high", "report", "2026-09-25 17:00", "high")
        check("pay in 99999999999 days", "pay in 99999999999 days", null)
    }
}
