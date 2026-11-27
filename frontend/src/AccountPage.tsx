import { useState, type FormEvent } from 'react'
import { changePassword, FormError, useAuth } from './auth'
import { FieldError } from './FieldError'
import { accountPath, onLinkClick, signInPath } from './navigation'
import { errorMessage } from './useRemote'

/** The signed-in Account's details, and changing its password. */
export function AccountPage() {
  const auth = useAuth()

  if (auth.status !== 'signedIn') {
    const signIn = signInPath(accountPath())
    return (
      <p>
        <a href={signIn} onClick={onLinkClick(signIn)}>
          Sign in
        </a>{' '}
        to see your account.
      </p>
    )
  }

  return (
    <>
      <h1>Your account</h1>
      <dl className="account-details">
        <dt>Name</dt>
        <dd>{auth.account.fullName}</dd>
        <dt>Email</dt>
        <dd>{auth.account.email}</dd>
      </dl>
      <ChangePasswordForm />
    </>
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
    <form className="sign-in" onSubmit={submit} noValidate>
      <h2>Change password</h2>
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
      {error && <p role="alert">{error.message}</p>}
      {changed && <p role="status">Your password has been changed. Other browsers have been signed out.</p>}
      <button type="submit" disabled={submitting}>
        {submitting ? 'Changing…' : 'Change password'}
      </button>
    </form>
  )
}
