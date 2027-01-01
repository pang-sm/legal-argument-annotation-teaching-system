export type RoleCode = 'ADMIN' | 'CREATOR' | 'ANNOTATOR' | 'ADJUDICATOR' | 'TEACHER' | 'STUDENT'

export interface Me {
  userId: string
  loginName: string
  displayName: string
  roles: RoleCode[]
  csrfToken: string
}

export interface PageView<T> {
  items: T[]
  page: number
  pageSize: number
  total: number
}

export interface GuideVersion {
  id: string
  versionCode: string
  state: string
  sourceHash: string
  effectiveAt?: string | null
  sourceName?: string | null
  revision: number
}

export interface GuideSection {
  id: string
  guideVersionId: string
  sectionKey: string
  title: string
  body: string
  exampleRef?: string
  ordinal: number
}

export interface LabelDefinition {
  id: string
  guideVersionId: string
  code: string
  baseType: string
  proposition: boolean
  sectionKey: string
  definition: string
}

export interface GuideRelationRule {
  code: string
  ordered: boolean
  minimumArguments: number
  maximumArguments?: number | null
  definition: string
}

export interface GuidePreview {
  originalName: string
  sourceHash: string
  suggestedVersion?: string | null
  text: string
  truncated: boolean
  parseNote: string
  warnings: string[]
}

export interface RuleSet {
  versionId: string
  versionCode: string
  sections: GuideSection[]
  labels: LabelDefinition[]
  relationRules?: GuideRelationRule[]
  revision?: number
}

export interface MemberView {
  userId: string
  displayName: string
  loginName: string
  memberKind: string
  active: boolean
  assignedAt: string
}

export interface TaskView {
  id: string
  name: string
  kind: 'FORMAL' | 'DEMO'
  demoState?: string | null
  documentType: string
  documentTitle: string
  answerPublic: boolean
  guideVersionId: string
  guideVersionCode: string
  scopeId: string
  scopeStartCp: number
  scopeEndCp: number
  reasonLengthCp: number
  myRole: 'MANAGER' | 'ADJUDICATOR' | 'ANNOTATOR' | 'VIEWER'
  revision: number
  activeSegId?: string | null
  currentFinalId?: string | null
  publishedDemoId?: string | null
  demoPreparedId?: string | null
  demoPreparedRevision?: number | null
  comparisonRoundState?: 'NONE' | 'FROZEN' | 'BLOCKED' | null
  myDraftSubmitted?: boolean | null
  myProposalState?: 'NOT_STARTED' | 'DRAFT' | 'SUBMITTED' | 'RETURNED' | null
  unifiedConfirmed: boolean
  finalExists: boolean
  annotatorCount: number
  submittedCount: number
  pendingReviews: number
  canAnnotate: boolean
  canAdjudicate: boolean
  members: MemberView[]
  createdAt: string
}

export interface Span {
  startCp: number
  endCp: number
}

export interface SegmentView {
  segmentId: string
  ordinal: number
  startCp: number
  endCp: number
  quote: string
  labelCode?: string | null
  propositionText?: string | null
}

export interface ProposalFeedback {
  proposalId: string
  note: string
  recordedAt: string
}

export interface ProposalView {
  feedback?: ProposalFeedback | null
  segVersionId?: string | null
  state: string
  revision: number
  spans: { segmentId?: string; ordinal: number; startCp: number; endCp: number; quote: string }[]
  reasonLengthCp: number
  reasonText: string
  warnings: string[]
}

export interface ProposalSummary {
  segVersionId: string
  ownerId: string
  ownerName: string
  state: string
  revision: number
  segmentCount: number
  boundaryEnds: number[]
}

export interface SegmentationComparison {
  taskId: string
  documentRevisionId: string
  scopeId: string
  scopeStartCp: number
  scopeEndCp: number
  scopeHash: string
  guideVersionId: string
  reasonText: string
  proposals: ProposalSummary[]
  confirmed: { segVersionId: string; boundaryEnds: number[]; proposalIds: string[]; metricId?: string | null } | null
  unifiedVersions?: { segVersionId: string; confirmedAt: string }[]
}

export type MigrationFlag = 'EXACT' | 'SPLIT' | 'MERGE' | 'OVERLAP' | 'UNMATCHED'

export interface SegmentationMigrationAdvice {
  oldSegVersionId: string
  newSegVersionId: string
  oldTextHash: string
  newTextHash: string
  requiresAlignment: boolean
  code: string
  entries: {
    oldSegmentId: string
    oldStartCp: number
    oldEndCp: number
    candidateNewSegmentIds: string[]
    flags: MigrationFlag[]
    candidates: {
      newSegmentId: string
      newStartCp: number
      newEndCp: number
      overlapCp: number
      oldCoverage: number
      newCoverage: number
      iou: number
      flags: MigrationFlag[]
    }[]
  }[]
  unmatchedNewSegmentIds: string[]
}

export interface ArgumentArg {
  segmentId?: string | null
  relationId?: string | null
}

export interface RelationNodeInput {
  id: string
  kind: 'S' | 'A' | 'J' | 'M' | 'I'
  args: ArgumentArg[]
}

export interface ElementInput {
  segmentId: string
  labelCode: string | null
  propositionText?: string | null
}

export interface ValidationIssue {
  code: string
  message: string
  path?: string
  objectId?: string
  guideSection?: string
}

export interface GraphNode {
  id: string
  kind: 'PROP' | 'REL'
  relation?: string | null
  label?: string | null
  x: number
  y: number
  width: number
  height: number
  relationIds: string[]
  segmentIds: string[]
}

export interface GraphEdge {
  from: string
  to: string
  arrow: boolean
  lateral: boolean
  relationIds: string[]
}

export interface GraphView {
  width: number
  height: number
  layered: boolean
  nodes: GraphNode[]
  edges: GraphEdge[]
}

export interface DraftView {
  propositionRoles?: Record<string, string>
  segVersionId: string
  guideVersionId: string
  revision: number
  segments: SegmentView[]
  elements: ElementInput[]
  relationNodes: RelationNodeInput[]
  roots: string[]
  expressions: string[]
  graph: GraphView
  graphStatus: string
  warnings: ValidationIssue[]
  submitted: boolean
  validity: string
  taskRevision: number
  activeSegVersionId: string
  staleSegmentation: boolean
}

export interface TaskProgress {
  submittedCount: number
}

export interface ComparisonSubmission {
  snapshotId: string
  ownerId: string
  ownerName: string
  submittedAt: string
  elementCount: number
  relationCount: number
}

export interface ElementDiff {
  segmentId: string
  labelA?: string | null
  labelB?: string | null
  kind: string
}

export interface RelationDiff {
  kind: string
  nodeA?: string | null
  nodeB?: string | null
  expressionA?: string | null
  expressionB?: string | null
  detail: string
}

export interface BoundaryDiff {
  kind: string
  position: number
  detail: string
}

export interface DiffReport {
  sameSegmentation: boolean
  boundaryDiffs: BoundaryDiff[]
  elementDiffs: ElementDiff[]
  relationDiffs: RelationDiff[]
  totalDifferences: number
}

export interface ComparisonResult {
  comparisonRoundId?: string
  segVersionId: string
  submissions: ComparisonSubmission[]
  differences: { snapshotA: string; snapshotB: string; report: DiffReport }[]
}

export interface DecisionView {
  id: string
  effective?: boolean
  sourceInvalid?: boolean
  targetKind: string
  targetKey: string
  action: string
  sourceSnapshotId?: string | null
  sourceItemId?: string | null
  decidedValue?: string | null
  reason: string
  decidedBy: string
  createdAt: string
  previousDecisionId?: string | null
}

export interface SubmissionColumn {
  snapshotId: string
  ownerId: string
  ownerName: string
  submittedAt: string
  contentHash: string
  labels: Record<string, string>
  expressions: string[]
  rootNodeIds: string[]
  valid: boolean
}

export interface ComparisonRoundMember {
  ownerId: string
  ownerName: string
  snapshotId?: string
  submittedAt?: string
  authorState: string
  valid?: boolean
}

export interface ComparisonRound {
  id: string
  revision: number
  state: string
  segVersionId: string
  guideVersionId: string
  baseFinalSnapshotId?: string
  members: ComparisonRoundMember[]
}

export interface ComparisonRoundWorkspace {
  currentRound?: ComparisonRound
  candidates: ComparisonRoundMember[]
  historicalSubmissions: (ComparisonRoundMember & { segVersionId: string })[]
  history: ComparisonRound[]
  newerSubmissionCount: number
  taskRevision: number
}

export interface RelationTarget {
  targetKey: string
  status: string
  sources: { snapshotId: string; rootNodeId: string; originalTargetKey?: string }[]
  decisionId?: string
}

export interface AdjudicationDraft {
  comparisonRoundId?: string
  roundRevision?: number
  roundBlocked?: boolean
  historyDecisions?: DecisionView[]
  relationTargets?: RelationTarget[]
  baseFinalRoots?: { targetKey: string; rootNodeId: string }[]
  segVersionId: string
  guideVersionId: string
  revision: number
  graphConfirmed: boolean
  elements: ElementInput[]
  relationNodes: RelationNodeInput[]
  roots: string[]
  expressions: string[]
  graph: GraphView
  warnings: ValidationIssue[]
  elementSources: Record<string, string>
  decisions: DecisionView[]
  submissions: SubmissionColumn[]
  pendingReviews: number
  resolvedReviews?: number
  validity: string
  taskRevision: number
}

export interface ReviewIssue {
  id: string
  revision?: number
  segVersionId?: string
  historical?: boolean
  taskId: string
  objectRef: string
  question: string
  state: string
  opinion?: string | null
  confirmedPerson?: string | null
  evidence?: string | null
  recordedBy: string
  resolvedAt?: string | null
  createdAt: string
}

export interface PlanSegment {
  key: string
  startCp: number
  endCp: number
  quote: string
  segmentId?: string | null
}

export interface TeachingScore {
  correct: number
  comparable: number
}

export type TeachingEligibility = 'STUDENT' | 'TRAINED_ANNOTATOR'

export interface TeachingCandidate {
  id: string
  displayName: string
  eligibility: TeachingEligibility
}

export interface ActivityMember {
  userId: string
  displayName: string
  eligibility: TeachingEligibility
  active: boolean
}

export interface ActivityView {
  id: string
  name: string
  teacherId: string
  teacherName: string
  scopeId: string
  documentTitle: string
  documentType: string
  guideVersionId: string
  state: string
  revision: number
  answerKeyId?: string | null
  answerVersion?: number | null
  answerPublished: boolean
  members: ActivityMember[]
  segments: PlanSegment[]
  memberCount: number
  submittedCount: number
  myRole: 'TEACHER' | 'LEARNER'
  demoTaskId?: string | null
  demoFinalSnapshotId?: string | null
  standardSegVersionId?: string | null
}

export interface AnswerItemView {
  id: string
  itemKey: string
  dimension: string
  expectedValue: string
  guideSection: string
  enabled: boolean
  answerStatus?: 'NOT_CONFIGURED' | 'ANSWERABLE' | 'UNANSWERABLE'
  unanswerableReason?: string | null
}

export interface AnswerKeyView {
  id: string
  activityId: string
  versionNo: number
  state: string
  items: AnswerItemView[]
}

export interface TrainingElement {
  segmentKey: string
  labelCode: string | null
  propositionText?: string | null
}

export interface TrainingRelation {
  id: string
  kind: string
  args: { segmentKey?: string | null; relationId?: string | null }[]
}

export interface TeachingAttemptCondition {
  segVersionId: string
}

export interface AttemptView {
  activityId: string
  revision: string
  state: string
  submitted: boolean
  segments: PlanSegment[]
  reasonText: string
  elements: TrainingElement[]
  relationNodes: TrainingRelation[]
  roots: string[]
  snapshotId?: string | null
  answerKeyId?: string | null
  answerVersion?: number | null
  correct?: number | null
  comparable?: number | null
  historicalScore?: TeachingScore | null
  standardSegVersionId?: string | null
  attemptNo?: number
  history?: TrainingSubmission[]
}

export interface TrainingSubmission {
  snapshotId: string
  attemptNo: number
  submittedAt: string
  answerVersion: number | null
}

export interface TeachingNote {
  id: string
  issueId: string
  version: number
  previousRevisionId: string | null
  noteKind: 'DIFFICULT_ITEM' | 'CALIBRATION_SUGGESTION'
  content: string
  sourceFeedbackIds: string[]
  createdBy: string
  createdAt: string
  revisedBy: string
  revisedAt: string
  current: boolean
}

export interface FeedbackView {
  feedbackId?: string | null
  itemKey: string
  dimension: string
  expected: string
  actual: string
  correct?: boolean | null
  difference: string
  guideRef: string
  answerKeyId: string
  answerVersion: number
  answerStatus?: 'ANSWERED' | 'NOT_ANSWERED' | 'UNANSWERABLE' | 'NOT_RECORDED'
}

export interface SummaryRow {
  learnerId: string
  displayName: string
  state: string
  answerKeyId?: string | null
  answerVersion?: number | null
  differences: FeedbackView[]
  correct?: number | null
  comparable?: number | null
  configured?: number | null
  answerable?: number | null
  answered?: number | null
  historicalScore?: TeachingScore | null
}

export interface SummaryView {
  activityId: string
  activityName: string
  memberCount: number
  submittedCount: number
  historicalSubmittedCount: number
  formerRows: SummaryRow[]
  rows: SummaryRow[]
  note: string
}

export interface ResultBundle {
  result: Record<string, unknown>
  svg: string
  graph: GraphView
  valid: boolean
  warnings: ValidationIssue[]
}

export interface ExportResult {
  exportId: string
  fileId: string
  format: string
  contentHash: string
  originalName: string
}

export interface ImportResult {
  documentId: string
  revisionId: string
  title: string
  documentType: string
  answerPublic: boolean
  frozenText: string
  textLengthCp: number
  revisionNo: number
  parseNote: string
  warnings: string[]
  candidateStartCp: number
  candidateEndCp: number
  candidateBasis: string
}

export interface MetricDefinition {
  id: string
  stage: string
  unit: string
  formula: string
  missingPolicy: string
  versionCode: string
  state: string
  confirmedBy?: string | null
  confirmedAt?: string | null
  algorithmCode?: string | null
  approvalEvidence?: string | null
  approvedBy?: string | null
  approvedOn?: string | null
}

export interface MetricView {
  id: string
  definitionId: string
  definitionCode: string
  value?: string | null
  numerator?: string | null
  denominator?: string | null
  evidence: string
  inputIds: string[]
  minimumValue?: string | null
  pairCount?: number | null
  scopeHash?: string
  createdAt?: string
  basisSegVersionId?: string | null
  passesFormalGate?: boolean
  currentContextValid?: boolean
  pairs?: {
    leftOwnerId: string
    rightOwnerId: string
    leftProposalId: string
    rightProposalId: string
    intersection: number
    union: number
    value: number
  }[]
}

export interface AdminUser {
  id: string
  loginName: string
  displayName: string
  status: string
  roles: string[]
  createdAt: string
  revision: number
}

export interface RoleApplication {
  id: string
  userId: string
  requestedRole: string
  state: string
  reason?: string | null
  decidedBy?: string | null
  decidedAt?: string | null
  createdAt: string
  revision: number
  applicantName?: string
  applicantRoles?: string[]
}

export interface CaseMetadata {
  caseNo?: string | null
  courtName?: string | null
  courtLevel?: string | null
  trialLevel?: string | null
  judgmentDate?: string | null
  caseNature?: string | null
  causeOfAction?: string | null
  resultType?: string | null
  caseName?: string | null
  publicationDate?: string | null
  caseType?: string | null
  relatedArticles?: string | null
  keyPoints?: string | null
  repositoryNo?: string | null
  holdingSummary?: string | null
}

export interface DocumentDetail {
  document: { id: string; documentType: string; title: string; answerPublic: boolean }
  revision: { id: string; frozenText: string; revisionNo: number }
  metadata: CaseMetadata
}
