package com.example.movittecapi.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * Revisa partidos nuevos cada NOTIF_INTERVALO_MIN minutos (por defecto 10), solo dentro del horario
 * NOTIF_HORA_INICIO a NOTIF_HORA_FIN (por defecto 7 a 23, hora de México). Fuera de horario no toca la
 * base de datos, así Neon (plan gratis) puede dormirse y no gasta horas de cómputo.
 */
@Component
public class NotificacionProgramador {

    private final NotificacionPartidosService servicio;
    private final FcmService fcm;
    private final int horaInicio;
    private final int horaFin;
    private final ZoneId zona;

    public NotificacionProgramador(NotificacionPartidosService servicio,
                                   FcmService fcm,
                                   @Value("${NOTIF_HORA_INICIO:7}") int horaInicio,
                                   @Value("${NOTIF_HORA_FIN:23}") int horaFin,
                                   @Value("${NOTIF_ZONA:America/Mexico_City}") String zona) {
        this.servicio = servicio;
        this.fcm = fcm;
        this.horaInicio = horaInicio;
        this.horaFin = horaFin;
        this.zona = ZoneId.of(zona);
    }

    @Scheduled(initialDelay = 120_000, fixedDelayString = "#{${NOTIF_INTERVALO_MIN:10} * 60000}")
    public void revisar() {
        if (!fcm.configurado()) return;
        int hora = ZonedDateTime.now(zona).getHour();
        if (hora < horaInicio || hora >= horaFin) return;
        try {
            NotificacionPartidosService.Resumen r = servicio.revisar();
            if (r.partidosAvisados() > 0) {
                System.out.println("[PUSH] partidos avisados: " + r.partidosAvisados() + ", push enviados: " + r.pushEnviados());
            }
        } catch (Exception e) {
            System.err.println("[PUSH] error en la revisión: " + e.getMessage());
        }
    }
}
