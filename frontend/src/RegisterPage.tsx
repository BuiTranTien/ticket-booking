import { Link, useNavigate } from 'react-router'
import { useState, type FormEvent } from 'react'
import { FormError, register, useAuth } from './auth'
import { FieldError } from './FieldError'
import { signInNext, signInPath } from './paths'
import { AuthLayout, SignedInAlready } from './ui'
import { errorMessage } from './useRemote'

/**
 * Self-registration (ADR 0006): always a Customer, signed in straight away, then back to where the
 * visitor came from. There is no email verification and no password recovery.
 */
export function RegisterPage() {
  const navigate = useNavigate()
  const auth = useAuth()
  const [email, setEmail] = useState('')
  const [fullName, setFullName] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState<FormError>()
  const [submitting, setSubmitting] = useState(false)
  const next = signInNext()

  if (auth.status === 'signedIn') {
    return <SignedInAlready email={auth.account.email} next={next} />
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setSubmitting(true)
    setError(undefined)
    try {
      await register(email, password, fullName)
      navigate(next)
    } catch (e) {
      setError(e instanceof FormError ? e : new FormError(`Could not register: ${errorMessage(e)}`))
      setSubmitting(false)
    }
  }

  const fields = error?.fieldErrors ?? {}
  const signIn = signInPath(next)
  return (
    <AuthLayout>
      <form className="form" onSubmit={submit} noValidate>
        <div>
          <h1>Register</h1>
          <p className="auth-switch">
            Already registered?{' '}
            <Link to={signIn}>
              Sign in
            </Link>
          </p>
        </div>
        <label>
          Full name
          <input
            autoComplete="name"
            required
            maxLength={100}
            value={fullName}
            aria-invalid={fields.fullName ? true : undefined}
            aria-describedby="full-name-error"
            onChange={(event) => setFullName(event.target.value)}
          />
          <FieldError id="full-name-error" label="Full name" messages={fields.fullName} />
        </label>
        <label>
          Email
          <input
            type="email"
            autoComplete="username"
            required
            placeholder="you@example.com"
            value={email}
            aria-invalid={fields.email ? true : undefined}
            aria-describedby="email-error"
            onChange={(event) => setEmail(event.target.value)}
          />
          <FieldError id="email-error" label="Email" messages={fields.email} />
        </label>
        <label>
          Password
          <input
            type="password"
            autoComplete="new-password"
            required
            minLength={8}
            value={password}
            aria-invalid={fields.password ? true : undefined}
            aria-describedby="password-hint password-error"
            onChange={(event) => setPassword(event.target.value)}
          />
          <span id="password-hint" className="field-hint">
            At least 8 characters.
          </span>
          <FieldError id="password-error" label="Password" messages={fields.password} />
        </label>
        {error && (
          <p role="alert" className="notice danger">
            {error.message}
          </p>
        )}
        <button type="submit" disabled={submitting}>
          {submitting ? 'Registering…' : 'Register'}
        </button>
      </form>
    </AuthLayout>
  )
}
