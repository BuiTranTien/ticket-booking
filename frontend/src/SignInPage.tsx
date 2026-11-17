import { useState, type FormEvent } from 'react'
import { signIn, SignInError, useAuth } from './auth'
import { navigate, onLinkClick, signInNext } from './navigation'
import { errorMessage } from './useRemote'

/** Email and password sign-in for the two demo Customers; there is no registration. */
export function SignInPage() {
  const auth = useAuth()
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState<string>()
  const [submitting, setSubmitting] = useState(false)

  if (auth.status === 'signedIn') {
    const next = signInNext()
    return (
      <p>
        You are signed in as {auth.customer.email}.{' '}
        <a href={next} onClick={onLinkClick(next)}>
          Continue
        </a>
      </p>
    )
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setSubmitting(true)
    setError(undefined)
    try {
      await signIn(email, password)
      navigate(signInNext())
    } catch (e) {
      setError(e instanceof SignInError ? e.message : `Could not sign in: ${errorMessage(e)}`)
      setSubmitting(false)
    }
  }

  return (
    <form className="sign-in" onSubmit={submit}>
      <h1>Sign in</h1>
      {auth.status === 'signedOut' && auth.notice && <p role="status">{auth.notice}</p>}
      <label>
        Email
        <input
          type="email"
          autoComplete="username"
          required
          value={email}
          onChange={(event) => setEmail(event.target.value)}
        />
      </label>
      <label>
        Password
        <input
          type="password"
          autoComplete="current-password"
          required
          value={password}
          onChange={(event) => setPassword(event.target.value)}
        />
      </label>
      {error && <p role="alert">{error}</p>}
      <button type="submit" disabled={submitting}>
        {submitting ? 'Signing in…' : 'Sign in'}
      </button>
    </form>
  )
}
