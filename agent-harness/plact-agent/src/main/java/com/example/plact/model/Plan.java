package com.example.plact.model;

import java.util.List;

/** Planner 产出的结构化计划。 */
public record Plan(List<PlanStep> steps) {}
