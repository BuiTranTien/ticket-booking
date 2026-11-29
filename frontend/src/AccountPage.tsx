import { useState, type FormEvent } from 'react'
import { changePassword, FormError, useAuth } from './auth'
import { FieldError } from './FieldError'
import { accountPath, signInPath } from './paths'
import { Icon, PageHeader, SignInPrompt } from './ui'
import { errorMessage } from './useRemote'

const ROLE_NAMES = { CUSTOMER: 'Customer', ORGANIZER: 'Organizer', ADMIN: 'Admin' } as const

/** The signed-in Account's details, and changing its password. */
export function AccountPage() {
  const auth = useAuth()

  if (auth.status !== 'signedIn') {
    const signIn = signInPath(accountPath())
    return <SignInPrompt to={signIn}>to see your account.</SignInPrompt>
  }

  const { fullName, email, role } = auth.account
  return (
    <div className="narrow">
      <PageHeader eyebrow="Settings" title="Your account" />
      <div className="stack">
        <section className="card">
          <div className="profile">
            <span className="avatar large" aria-hidden="true">
              {(fullName.trim() || email).charAt(0)}
            </span>
            <div>
              <h2>{fullName}</h2>
              <p>
                <span className="badge role">{ROLE_NAMES[role]}</span>
              </p>
            </div>
          </div>
          <dl className="account-details">
            <dt>Name</dt>
            <dd>{fullName}</dd>
            <dt>Email</dt>
            <dd>{email}</dd>
          </dl>
        </section>
        <section className="card">
          <ChangePasswordForm />
        </section>
      </div>
    </div>
  )
}

/** Signs out every other browser of this Account; this one stays signed in. */
function ChangePasswordForm() {
  const [currentPassword, setCurrentPassword] = useState('')
  const [newPassword, setNewPassword] = useState('')
  const [error, setError] = useState<FormError>()
  const [changed, setChanged] = useState(false)
  const [submitting, setSubmitting] = useState(false)

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setSubmitting(true)
    setError(undefined)
    setChanged(false)
    try {
      await changePassword(currentPassword, newPassword)
      setCurrentPassword('')
      setNewPassword('')
      setChanged(true)
    } catch (e) {
      setError(e instanceof FormError ? e : new FormError(`Could not change the password: ${errorMessage(e)}`))
    } finally {
      setSubmitting(false)
    }
  }

  const fields = error?.fieldErrors ?? {}
  return (
    <form className="form" onSubmit={submit} noValidate>
      <h2 className="card-title">
        <Icon name="lock" />
        Change password
      </h2>
      <label>
        Current password
        <input
          type="password"
          autoComplete="current-password"
          required
          value={currentPassword}
          aria-invalid={fields.currentPassword ? true : undefined}
          aria-describedby="current-password-error"
          onChange={(event) => setCurrentPassword(event.target.value)}
        />
        <FieldError id="current-password-error" label="Current password" messages={fields.currentPassword} />
      </label>
      <label>
        New password
        <input
          type="password"
          autoComplete="new-password"
          required
          minLength={8}
          value={newPassword}
          aria-invalid={fields.newPassword ? true : undefined}
          aria-describedby="new-password-hint new-password-error"
          onChange={(event) => setNewPassword(event.target.value)}
        />
        <span id="new-password-hint" className="field-hint">
          At least 8 characters. Every other browser signed in to this account will be signed out.
        </span>
        <FieldError id="new-password-error" label="New password" messages={fields.newPassword} />
      </label>
      {error && (
        <p role="alert" className="notice danger">
          {error.message}
        </p>
      )}
      {changed && (
        <p role="status" className="notice success">
          Your password has been changed. Other browsers have been signed out.
        </p>
      )}
      <button type="submit" disabled={submitting}>
        {submitting ? 'Changing…' : 'Change password'}
      </button>
    </form>
  )
}
