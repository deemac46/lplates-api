package com.dmc.lplates.inbound.dtos;

import java.time.LocalDate;
import java.time.LocalTime;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class RescheduleLessonRequest {
    private LocalDate scheduledDate;
    private LocalTime scheduledTime;
    private String reason;
}
