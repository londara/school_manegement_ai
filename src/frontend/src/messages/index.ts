// req: NFR-USE-01 (Khmer first, English second) — one file per screen area so areas can grow independently.
import enBase from "./en.json";
import enAcademic from "./en/academic.json";
import enAttendance from "./en/attendance.json";
import enClasses from "./en/classes.json";
import enCommunication from "./en/communication.json";
import enFamily from "./en/family.json";
import enPeople from "./en/people.json";
import enRecords from "./en/records.json";
import enReports from "./en/reports.json";
import enScores from "./en/scores.json";
import kmBase from "./km.json";
import kmAcademic from "./km/academic.json";
import kmAttendance from "./km/attendance.json";
import kmClasses from "./km/classes.json";
import kmCommunication from "./km/communication.json";
import kmFamily from "./km/family.json";
import kmPeople from "./km/people.json";
import kmRecords from "./km/records.json";
import kmReports from "./km/reports.json";
import kmScores from "./km/scores.json";

/** All messages per language: the base file plus the area files (academic, people, classes, attendance, scores, family, communication, records, reports). */
export const MESSAGES = {
  km: { ...kmBase, ...kmAcademic, ...kmPeople, ...kmClasses, ...kmAttendance, ...kmScores, ...kmFamily, ...kmCommunication, ...kmRecords, ...kmReports },
  en: { ...enBase, ...enAcademic, ...enPeople, ...enClasses, ...enAttendance, ...enScores, ...enFamily, ...enCommunication, ...enRecords, ...enReports },
};
