"use strict";
(function (root) {
  const periodTimes = [
    ["08:00", "09:35"],
    ["10:05", "11:40"],
    ["14:00", "15:35"],
    ["16:05", "17:40"],
    ["18:30", "20:05"],
    ["20:05", "21:35"],
  ];

  function toMinutes(value) {
    const [hours, minutes] = value.split(":").map(Number);
    return hours * 60 + minutes;
  }

  function sectionClockRange(course) {
    const start = Number(course.start), end = Number(course.end);
    if (!Number.isInteger(start) || !Number.isInteger(end) || start < 1 || end > 12 || end < start) return null;
    return [toMinutes(periodTimes[Math.floor((start - 1) / 2)][0]), toMinutes(periodTimes[Math.floor((end - 1) / 2)][1])];
  }

  function normalizeManualSlot(start, end) {
    return start >= 11 && end >= start && end <= 12 ? { start: 9, end: 12 } : { start, end };
  }

  function parseClockRange(value) {
    const match = String(value || "").replace(/：/g, ":").match(/(\d{1,2}):(\d{2})\s*[-~～—–至到]\s*(\d{1,2}):(\d{2})/);
    if (!match) return null;
    const hoursStart = Number(match[1]), minutesStart = Number(match[2]);
    const hoursEnd = Number(match[3]), minutesEnd = Number(match[4]);
    if (hoursStart > 23 || hoursEnd > 23 || minutesStart > 59 || minutesEnd > 59) return null;
    const start = hoursStart * 60 + minutesStart, end = hoursEnd * 60 + minutesEnd;
    return end > start ? [start, end] : null;
  }

  function clockRange(course) {
    return parseClockRange(course.time) || sectionClockRange(course);
  }

  function timeRuleMismatch(course) {
    const raw = String(course.time || "").trim();
    const expected = sectionClockRange(course);
    if (!raw || !expected) return null;
    const actual = parseClockRange(raw);
    return !actual || actual[0] !== expected[0] || actual[1] !== expected[1] ? { raw, actual, expected } : null;
  }

  function markConflicts(courses) {
    const result = courses.map((course) => ({ ...course, conflictsWith: [], conflictGroup: null }));
    const parents = result.map((_, index) => index);
    function groupOf(index) {
      while (parents[index] !== index) index = parents[index];
      return index;
    }
    for (let i = 0; i < result.length; i++) {
      for (let j = i + 1; j < result.length; j++) {
        const a = result[i], b = result[j];
        if (a.day !== b.day || a.id === b.id) continue;
        const aTime = clockRange(a), bTime = clockRange(b);
        const overlap = aTime && bTime ? aTime[0] < bTime[1] && bTime[0] < aTime[1] : a.start <= b.end && b.start <= a.end;
        if (overlap) {
          a.conflictsWith.push(b.name);
          b.conflictsWith.push(a.name);
          parents[groupOf(j)] = groupOf(i);
        }
      }
    }
    result.forEach((course, index) => {
      if (course.conflictsWith.length) course.conflictGroup = groupOf(index);
    });
    return result;
  }

  function layoutCourses(courses) {
    const positioned = courses.map((course) => ({ ...course, lane: 0, lanes: 1 })).sort((a, b) => a.start - b.start || a.end - b.end);
    let group = [], groupEnd = 0;
    function finishGroup() {
      const ends = [];
      for (const course of group) {
        let lane = ends.findIndex((end) => end < course.start);
        if (lane < 0) lane = ends.length;
        ends[lane] = course.end;
        course.lane = lane;
      }
      for (const course of group) course.lanes = ends.length;
    }
    for (const course of positioned) {
      if (group.length && course.start > groupEnd) { finishGroup(); group = []; groupEnd = 0; }
      group.push(course);
      groupEnd = Math.max(groupEnd, course.end);
    }
    finishGroup();
    return positioned;
  }
  function groupCourses(courses) {
    const entries = [], groups = new Map();
    for (const course of courses) {
      const group = course.conflictGroup;
      const entry = groups.get(group);
      if (entry) {
        entry.start = Math.min(entry.start, course.start);
        entry.end = Math.max(entry.end, course.end);
        entry.courses.push(course);
      } else {
        const item = { start: course.start, end: course.end, name: course.name, courses: [course] };
        entries.push(item);
        if (group != null) groups.set(group, item);
      }
    }
    return entries.sort((a, b) => a.start - b.start || a.end - b.end || a.name.localeCompare(b.name));
  }

  function stackCourses(courses) {
    const stacks = [];
    for (const entry of groupCourses(courses)) {
      const previous = stacks[stacks.length - 1];
      if (!previous || entry.start > previous.end) {
        stacks.push({ start: entry.start, end: entry.end, entries: [entry] });
      } else {
        previous.end = Math.max(previous.end, entry.end);
        previous.entries.push(entry);
      }
    }
    return stacks;
  }

  const logic = { clockRange, sectionClockRange, parseClockRange, timeRuleMismatch, normalizeManualSlot, markConflicts, layoutCourses, groupCourses, stackCourses };
  if (typeof module !== "undefined" && module.exports) module.exports = logic;
  else root.ScheduleLogic = logic;
})(typeof window !== "undefined" ? window : globalThis);
