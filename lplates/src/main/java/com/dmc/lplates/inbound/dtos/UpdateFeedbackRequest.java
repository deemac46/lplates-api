package com.dmc.lplates.inbound.dtos;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class UpdateFeedbackRequest {
    private Integer rating;
    private String comment;
}
