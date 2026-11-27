/**
 * What the server found wrong with one form field, said as a sentence after the field's label,
 * such as "Password must be at least 8 characters". Renders nothing when the field is fine.
 */
export function FieldError({ id, label, messages }: { id: string; label: string; messages?: string[] }) {
  if (!messages || messages.length === 0) {
    return null
  }
  return (
    <span id={id} className="field-error">
      {messages.map((message) => `${label} ${message}.`).join(' ')}
    </span>
  )
}
